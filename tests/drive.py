"""Run the real drive subcommand and remote Python against a synthetic Colab."""
import contextlib
import io
import json
import sys
import threading
from types import SimpleNamespace as Record
from unittest.mock import Mock, patch

import mobile
from colab_cli.runtime import ColabRuntime


def verify(invoke, state, active):
    path = "/content/drive"
    consent = "https://accounts.google.com/test?state=synthetic"
    request = state.client.session.request
    choice = "0"
    approve = "ok"
    mounted = None
    challenge = consent
    selections = []
    drive = Mock()
    events = []
    final_success = True

    def android(action, value):
        if action == "drive-select":
            selections.append(json.loads(value))
            return choice
        assert action == "drive-consent" and value == consent
        events.append("browser")
        return approve

    def flush(**kwargs):
        nonlocal mounted
        mounted = None

    def execute(runtime, code, **kwargs):
        events.append("interactive" if kwargs["allow_stdin"] else "probe")
        def mount(target, **kwargs):
            nonlocal mounted
            assert mounted is None
            assert events[-2:] == ["propagated", "interactive"]
            ws = Mock()
            sent = threading.Event()
            ws.stdin_channel.send.side_effect = lambda reply: sent.set()
            message = {"metadata": {"colab_msg_id": "test"},
                       "content": {"request": {"authType": "dfs_ephemeral"}}}
            assert runtime.colab_request_hook(message, ws)
            assert sent.wait(5)
            ws.stdin_channel.send.assert_called_once()
            value = ws.session.msg.call_args.args[1]["value"]
            assert ("error" in value) == (approve != "ok" or challenge != consent)
            if approve == "ok" and challenge == consent:
                mounted = target

        def mounts(filename):
            assert filename == "/proc/self/mounts"
            return io.StringIO(f"drive {mounted} fuse.drive rw 0 0\n" if mounted else "")

        drive.mount.side_effect = mount
        drive.flush_and_unmount.side_effect = flush
        out = io.StringIO()
        with patch.dict(sys.modules, {"google.colab": Record(drive=drive)}), \
                patch("builtins.open", mounts), patch("os.path.realpath", lambda p: p), \
                patch("os.path.isdir", lambda p: p == f"{mounted}/MyDrive"), \
                contextlib.redirect_stdout(out):
            exec(code, {})
        return [dict(output_type="stream", name="stdout", text=out.getvalue())]

    def response(method, url, **kwargs):
        assert url.startswith("https://example.invalid/tun/m/credentials-propagation/")
        if method == "GET":
            body = {"token": "test"}
        elif kwargs["params"]["dryrun"] == "true":
            body = {"unauthorized_redirect_uri": challenge}
        else:
            assert approve == "ok" and challenge == consent
            events.append("propagated")
            body = {"success": final_success}
        return Record(status_code=200, text=json.dumps(body))

    request.side_effect = response
    with patch.object(mobile, "android", android), patch.object(ColabRuntime, "execute_code", execute):
        invoke("drive", "status", exit_code=1, expect="没有可管理")
        choice = "-1"
        invoke("drive", "mount", exit_code=1, expect="取消")
        assert not active
        choice = "0"
        invoke("drive", "mount", expect="已挂载")
        assert events == ["probe", "browser", "propagated", "interactive"]
        assert mounted == path and selections[-1] == ["mount", []]
        assert len(active) == 1 and request.call_count == 3
        name, = state.store.list()
        args = ["-s", name]
        invoke("drive", "status", *args, expect="已挂载")
        invoke("drive", "mount", *args, expect="已挂载")
        assert request.call_count == 3
        invoke("drive", "create", *args, exit_code=1, expect="已存在")
        invoke("drive", "remount", *args, expect="已挂载")
        assert drive.mount.call_count == 2 and drive.flush_and_unmount.call_count == 1
        invoke("drive", "unmount", *args, expect="未挂载")
        invoke("drive", "status", *args, exit_code=3, expect="未挂载")
        invoke("drive", "mount", *args, "--path=/content/../tmp", exit_code=1)
        assert not mounted
        approve = "cancel"
        invoke("drive", "mount", *args, exit_code=1, expect="取消")
        assert len(active) == 1 and request.call_count == 8
        challenge = "https://example.invalid/consent"
        invoke("drive", "create", "-s", "bad", exit_code=1, expect="授权地址")
        assert not state.store.get("bad") and len(active) == 1
        approve = "ok"
        challenge = consent
        final_success = False
        invoke("drive", "mount", *args, exit_code=1, expect="授权未通过")
        assert not mounted and events[-1] == "propagated"
        final_success = True
        def drop_after_result(runtime, code, **kwargs):
            result = execute(runtime, code, **kwargs)
            if kwargs["allow_stdin"]:
                raise RuntimeError("Connection was lost.")
            return result

        with patch.object(ColabRuntime, "execute_code", drop_after_result):
            invoke("drive", "mount", *args, expect="重新检查")
            assert events[-2:] == ["interactive", "probe"] and mounted == path
            assert drive.mount.call_count == 3
        invoke("drive", "unmount", *args)
        with patch.object(ColabRuntime, "execute_code", side_effect=RuntimeError("Connection was lost.")):
            invoke("drive", "status", *args, exit_code=1, expect="WebSocket")
        with patch.object(ColabRuntime, "execute_code", return_value=[]):
            invoke("drive", "mount", *args, exit_code=1, expect="无法确认")
        invoke("drive", "create", "-s", "second", "--path=/content/files", expect="已挂载")
        assert mounted == "/content/files"
        choice = "1"
        invoke("drive", "status", "--path=/content/files", expect="second")
        assert selections[-1] == ["status", [name, "second"]]
        invoke("stop", "--all", expect="Stopped 2")
        assert not active
    print("Drive selection, consent, verification, cleanup and remount passed")
