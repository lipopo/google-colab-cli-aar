"""Offline CLI contracts inside the AAR. Never use an account or allocate a VM."""
import base64
import io
import json
import os
import queue
import runpy
import sys
import tempfile
from datetime import datetime, timedelta, timezone
from pathlib import Path
from types import SimpleNamespace as Record
from unittest.mock import Mock, patch
from unittest import TestCase


def offline(event, args):
    if event in {"socket.connect", "socket.getaddrinfo", "subprocess.Popen"}:
        raise AssertionError(f"Unexpected external operation: {event}")


def streaming():
    """Replace the socket transport but run the real Jupyter message loop."""
    import requests
    from colab_cli.runtime import ColabRuntime

    def message(kind, parent="ours", **content):
        return dict(header=dict(msg_type=kind), parent_header=dict(msg_id=parent), content=content)

    runtime = ColabRuntime("https://example.invalid", "fixture")
    with patch("jupyter_kernel_client.KernelClient") as factory, \
            patch("colab_cli.runtime.time.sleep") as wait:
        kernel = factory.return_value
        kernel.start.side_effect = [requests.exceptions.ConnectTimeout(), None]
        client = runtime.kernel_client._manager.client
        assert factory.call_count == 2
        wait.assert_called_once_with(2)
        client.execute.return_value = "ours"
        client.get_iopub_msg.side_effect = [
            message("stream", "other", name="stdout", text="ignore"),
            message("stream", name="stdout", text="first"),
            message("stream", name="stderr", text="second"),
            message("status", execution_state="idle"),
        ]
        client.get_shell_msg.return_value = message("execute_reply", status="ok")
        emitted = []
        outputs = runtime.execute_code("sample", output_hook=emitted.append, timeout=5)
        assert outputs == emitted
        assert [(o["name"], o["text"]) for o in outputs] == [
            ("stdout", "first"), ("stderr", "second")]
        client.execute.assert_called_once_with("sample", allow_stdin=False)
        client.get_iopub_msg.side_effect = queue.Empty
        with TestCase().assertRaisesRegex(TimeoutError, "waiting for output"):
            runtime.execute_code("silent", timeout=0.01)
        client.connection_ready.is_set.return_value = False
        with TestCase().assertRaisesRegex(RuntimeError, "Connection was lost"):
            runtime.execute_code("dropped", timeout=1)
        runtime.stop()
        client.stop_channels.assert_called_once()
        client.kernel_socket.close.assert_called_once()


def drive_handshake(invoke, args, state):
    """Simulate Drive credential propagation without any consent or actual tokens."""
    from colab_cli.runtime import ColabRuntime
    state.client.colab_domain = "https://example.invalid"

    def execute(runtime, code, **kwargs):
        ws = Mock()
        msg = {"metadata": {"colab_msg_id": "fixture"},
               "content": {"request": {"authType": "dfs_ephemeral"}}}
        assert runtime.colab_request_hook(msg, ws)
        ws.session.msg.assert_called_once_with(
            "input_reply", {"value": {"type": "colab_reply", "colab_msg_id": "fixture"}})
        ws.stdin_channel.send.assert_called_once()
        return []

    with patch.object(ColabRuntime, "execute_code", execute), \
            patch("colab_cli.commands.automation.get_credentials") as credentials:
        request = credentials.return_value.request
        request.side_effect = [
            Record(status_code=200, text='{"token":"fixture"}'),
            Record(status_code=200, text='{"success":true}'),
            Record(status_code=200, text='{"success":true}'),
            Record(status_code=403, text='denied'),
        ]
        invoke("drivemount", *args, expect="Credentials propagated")
        invoke("drivemount", *args, expect="HTTP 403")
        assert [call.args[0] for call in request.call_args_list] == ["GET", "POST", "POST", "GET"]


def exercise():
    import mobile
    import nbformat
    from typer.testing import CliRunner
    from colab_cli import auth, auto_update, cli
    from colab_cli.common import state
    from colab_cli.commands import execution
    from colab_cli.runtime import ColabRuntime

    # Install the production adapters once. Invoke the same Typer app with
    # controlled streams, resetting the session cache between invocations.
    adc = Path("application_default_credentials.json")
    adc.write_text(json.dumps(dict(type="authorized_user", client_id="synthetic-adc",
                                   client_secret="fixture", refresh_token="fixture")))
    piped = execution.is_stdin_tty
    with patch.object(cli, "main"):
        mobile.main()
    runner = CliRunner()
    seen = set()

    def invoke(command, *args, stdin="", exit_code=0, expect=""):
        state._sessions = None
        tty = execution.is_stdin_tty if command == "repl" else piped
        with patch.object(execution, "is_stdin_tty", tty):
            result = runner.invoke(cli.app, [command, *args], input=stdin, catch_exceptions=False)
        assert result.exit_code == exit_code, (command, result.exit_code, result.output)
        assert expect in result.output, (command, expect, result.output)
        seen.add(command)
        return result.output

    invoke("help", "exec", expect="--output-image")
    invoke("version", expect="0.7.1+8ba63ff")
    for name in ("readme", "skill"):
        body = invoke(name)
        assert len(body) > 1000 and body == invoke(name.upper())

    with patch.object(auto_update, "_fetch_pypi", return_value={"info": {"version": "9.1.2"}}), \
            patch.object(auto_update, "_fetch_notices", return_value=[]):
        invoke("update", expect="9.1.2")
        invoke("update", "--install", exit_code=1, expect="only supported")
        assert state.settings_store.load().latest_version == "9.1.2"

    # Exercise persisted OAuth refresh with a synthetic Android keyring.
    keyring = {"value": json.dumps(dict(client_id="test", client_secret="fixture",
                                       refresh_token="fixture", expiry="2000-01-01T00:00:00Z"))}
    urls = []

    def bridge(action, value=""):
        if action == "get":
            return keyring.get("value", "")
        if action == "save":
            keyring["value"] = value
        elif action == "delete":
            keyring.pop("value", None)
        elif action == "browse":
            urls.append(value)
        elif action == "edit":
            assert Path(value).read_bytes() == payload
            Path(value).write_bytes(b"edited")
        else:
            raise AssertionError(action)
        return "ok"

    mobile.android = bridge

    def refresh(creds, request):
        creds.token = "renewed"
        creds.expiry = datetime.now(timezone.utc).replace(tzinfo=None) + timedelta(hours=1)

    with patch.object(auth.Credentials, "refresh", refresh), \
            patch("urllib.request.urlopen", return_value=io.BytesIO(b'{"expires_in":3600}')):
        invoke("whoami", expect="60m")
        assert json.loads(keyring["value"])["token"] == "renewed"
    invoke("logout", expect="Logged out")
    assert not keyring
    with patch.object(auth.Credentials, "refresh", refresh), \
            patch("urllib.request.urlopen", return_value=io.BytesIO(b'{"expires_in":3600}')):
        result = runner.invoke(cli.app, ["--auth", "adc", "whoami"], catch_exceptions=False)
        assert result.exit_code == 0 and "Auth provider: adc" in result.output
        assert not keyring and adc.is_file()
    invoke("pay")
    assert urls == ["https://colab.research.google.com/signup"]

    # Fake only the backend, preserving real state, validation and history.
    client = state._client = Mock()
    client.check_api_access.return_value = (True, False)
    assert "FAILED" in invoke("test-public-api", expect="OK")
    client.get_consumption_user_info.return_value = Record(
        paid_compute_units_balance=12.5, consumption_rate_hourly=0.5, assignments_count=2)
    invoke("usage", expect="12.50")
    active = {}

    def assign(uid, *, variant, accelerator, shape):
        endpoint = str(uid)
        info = Record(token="test", url="https://example.invalid",
                      expires_at=lambda: datetime.now(timezone.utc) + timedelta(hours=1))
        active[endpoint] = Record(endpoint=endpoint, runtime_proxy_info=info,
                                  variant=variant, accelerator=accelerator, machine_shape=shape)
        return active[endpoint]

    client.assign.side_effect = assign
    client.list_assignments.side_effect = lambda: list(active.values())
    client.unassign.side_effect = active.pop
    invoke("new", "-s", "cpu", expect="READY")
    invoke("start", "-s", "gpu", "--gpu", "T4", expect="READY")
    invoke("new", "-s", "tpu", "--tpu", "v5e1", expect="READY")
    assert len(active) == 3
    invoke("sessions", expect="cpu")
    invoke("status", "-s", "gpu", expect="T4")
    invoke("status", "-s", "tpu", expect="IDLE")
    session = state.store.get("cpu")
    session.token_expires_at = None
    state.store.add(session)
    active[session.endpoint].runtime_proxy_info.token = "replaced"
    args = ["-s", "cpu"]
    invoke("url", *args, "--open", expect=session.endpoint)
    assert urls[-1].endswith("/tun/m/" + session.endpoint)
    drive_handshake(invoke, args, state)

    payload = bytes(range(256))
    Path("source.bin").write_bytes(payload)
    with patch("requests.request") as http:
        response = http.return_value
        response.status_code = 200
        invoke("upload", *args, "source.bin", "content/data.bin", expect="Uploaded")
        assert state.store.get("cpu").token == "replaced"
        uploaded = http.call_args.kwargs["json"]
        assert base64.b64decode(uploaded["content"]) == payload
        response.json.return_value = {"type": "directory", "content": [uploaded]}
        invoke("ls", *args, expect="data.bin")
        response.json.return_value = uploaded
        invoke("download", *args, "content/data.bin", "out.bin")
        assert Path("out.bin").read_bytes() == payload
        invoke("edit", *args, "content/data.bin", expect="Edited and uploaded")
        assert base64.b64decode(http.call_args.kwargs["json"]["content"]) == b"edited"
        invoke("rm", *args, "content/data.bin")
        assert http.call_args.args[0] == "DELETE"

    with patch("subprocess.call", return_value=7) as ssh:
        invoke("ssh", *args, "-i", "id_test", "--", "echo", "ok", exit_code=7)
        argv = ssh.call_args.args[0]
        assert argv[0].endswith("libssh.so") and "-T" in argv
        assert any("-m mobile ssh" in arg for arg in argv) and "echo ok" in argv[-1]

    png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    submitted = []

    def kernel(code, output_hook=None, **kwargs):
        submitted.append((code, kwargs))
        if "raise SystemExit" in code:
            outputs = [dict(output_type="error", ename="SystemExit", evalue="7", traceback=[])]
        elif "plot()" in code:
            outputs = [dict(output_type="display_data", data={"image/png": png})]
        else:
            outputs = [dict(output_type="stream", name="stdout", text="fixture-result\n")]
        if output_hook:
            for output in outputs:
                output_hook(output)
        return outputs

    with patch.object(ColabRuntime, "execute_code", side_effect=kernel) as execute, \
            patch.object(ColabRuntime, "restart") as restart, patch.object(ColabRuntime, "stop"):
        invoke("restart-kernel", *args)
        restart.assert_called_once()
        notebook = nbformat.v4.new_notebook(cells=[
            nbformat.v4.new_markdown_cell("intro"), nbformat.v4.new_code_cell("print(42)"),
            nbformat.v4.new_code_cell("plot()")])
        nbformat.write(notebook, "test.ipynb")
        invoke("exec", *args, "-f", "test.ipynb", "--output-image", "plot.png", expect="2/2")
        saved = nbformat.read("test_output.ipynb", as_version=4)
        assert saved.cells[1].outputs[0].text == "fixture-result\n"
        assert saved.cells[2].outputs[0].data["image/png"] == png
        assert Path("plot.png").read_bytes() == base64.b64decode(png)
        invoke("exec", *args, stdin="raise SystemExit(7)", exit_code=7)
        assert state.store.get("cpu").running is None
        invoke("repl", *args, stdin="print(1)\n/quit\n", expect="Goodbye")
        assert submitted[-1][0] == "print(1)"
        for command, params, needle in [
            ("auth", [], "auth.authenticate_user()"),
            ("drivemount", ["/content/test drive"], "drive.mount('/content/test drive')"),
            ("install", ["pandas"], "packages = ['pandas']"),
        ]:
            invoke(command, *args, *params, expect="fixture-result")
            code, options = submitted[-1]
            assert needle in code and options["allow_stdin"] == (command != "install")
            compile(code, command, "exec")
        Path("job.py").write_text("raise SystemExit(7)")
        invoke("run", "-s", "job", "job.py", "arg1", exit_code=7, expect="terminated")
        assert "['job.py', 'arg1']" in submitted[-1][0]
        assert state.store.get("job") is None and len(active) == 3
        execute.side_effect = ConnectionError("offline")
        try:
            invoke("run", "-s", "drop", "job.py")
        except ConnectionError as exc:
            assert str(exc) == "offline"
        else:
            raise AssertionError("lost transport error")
        assert state.store.get("drop") is None and len(active) == 3
        invoke("stop", "--all", expect="Stopped 3")
        assert not active and not state.store.list()

    for ext in ("ipynb", "md", "txt", "jsonl"):
        target = Path("history." + ext)
        invoke("log", *args, "-o", str(target))
        assert "print(42)" in target.read_text()
    runpy.run_path(str(Path(__file__).with_name("drive.py")))["verify"](invoke, state, active)
    registered = {c.name or c.callback.__name__.replace("_", "-") for c in cli.app.registered_commands}
    assert seen == registered, registered.symmetric_difference(seen)
    streaming()
    print(f"Offline contracts passed: {len(seen)} entries, "
          f"{len(set(c.callback for c in cli.app.registered_commands))} distinct commands")


if __name__ == "__main__":
    from contextlib import chdir
    sys.addaudithook(offline)
    with tempfile.TemporaryDirectory() as tmp, chdir(tmp):
        os.environ.update(HOME=tmp, COLAB_INTERACTIVE="1")
        exercise()
