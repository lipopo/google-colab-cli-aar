"""Android request dispatcher. Pin all destructive actions and SSH to an endpoint ID."""
import contextlib
import json
import logging
import os
from pathlib import Path
import re
import shlex
import sys

import filelock
import requests
from colab_cli import auth
from colab_cli.commands import session, ssh
from colab_cli.common import state
from colab_cli.state import SessionState
from mobile_monitor import LoginRequired, error_code, identifier


class Failure(Exception):
    pass


def find(sid):
    for a in state.client.list_assignments():
        if identifier(a.endpoint) == sid:
            return a
    raise Failure("LOST")


def pin(a, name):
    info = a.runtime_proxy_info
    return SessionState(name=name, endpoint=a.endpoint, token=info.token, url=info.url,
                        token_expires_at=info.expires_at(), variant=a.variant.name,
                        accelerator=a.accelerator.value, machine_shape=a.machine_shape.name)


def describe(a, name):
    return dict(id=identifier(a.endpoint), name=name, variant=a.variant.name,
                accelerator=a.accelerator.value, shape=a.machine_shape.name)


def proxy():
    # This dedicated proxy never executes the upstream auto-create path.
    a = find(os.environ["COLAB_SDK_ID"])
    return ssh._run_proxy_bridge(pin(a, "sdk"), None, False, ssh._CMD_SSH_MODE)


def ssh_args():
    cmd = shlex.join([sys.executable, "-BPu", "-m", "mobile", "_sdk_proxy"])
    with filelock.FileLock(str(Path.home() / ".sdk-key.lock"), timeout=15):
        args = ssh._ssh_base_args(cmd, None)
    return args + ["-o", "BatchMode=yes", "-o", "ConnectTimeout=25", "-T", ssh._SSH_HOST,
                   """cd /content && python3 -I -u -c 'import sys,json;exec(json.loads(sys.stdin.buffer.readline()))'"""]


def remote(sid, request):
    from mobile_transport import exchange
    try:
        return exchange(ssh_args(), dict(os.environ, COLAB_SDK_ID=sid), request)
    except (BrokenPipeError, EOFError):
        # Only an authoritative list can establish loss, not an SSH failure.
        find(sid)
        raise Failure("DISCONNECTED")


def hardware(sid, info):
    data = remote(sid, {"op": "metrics"})
    try:
        r = requests.get(info.url.rstrip("/") + "/api/kernels",
                         params={"authuser": "0", "colab-runtime-proxy-token": info.token},
                         timeout=(4, 6), allow_redirects=False)
        if r.status_code == 200:
            states = [k["execution_state"] for k in r.json()]
            data["kernel"] = ("NONE" if not states else "BUSY" if "busy" in states
                              else "IDLE" if all(v == "idle" for v in states) else "UNKNOWN")
    except (requests.RequestException, TypeError, ValueError, KeyError):
        pass
    return data


def lifecycle(req):
    op = req["op"]
    name = req.get("name")
    if op in ("create", "attach"):
        if not re.fullmatch(r"[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,63}", name or ""):
            raise Failure("INVALID_NAME")
        if state.store.get(name):
            raise Failure("NAME_IN_USE")
    if op == "create":
        session.new(session=name, gpu=req.get("gpu"), tpu=req.get("tpu"), high_mem=req["highMem"])
        s = state.store.get(name)
        return dict(id=identifier(s.endpoint), name=s.name, accelerator=s.accelerator,
                    variant=s.variant, shape=s.machine_shape)
    local = state.store.list()
    names = {s.endpoint: s.name for s in local.values()}
    if op == "list":
        return dict(sessions=[describe(a, names.get(a.endpoint)) for a in state.client.list_assignments()])
    a = find(req["id"])
    saved = names.get(a.endpoint)
    if op == "attach":
        if saved is not None:
            raise Failure("ALREADY_ATTACHED")
        state.store.add(pin(a, name))
        return describe(a, name)
    if op == "stop":
        state.client.unassign(a.endpoint)
        for s in local.values():
            if s.endpoint == a.endpoint and getattr(state.store.get(s.name), "endpoint", None) == a.endpoint:
                state.store.remove(s.name)
                state.history.log_event(s.name, "session_terminated", {"reason": "user_requested"})
        return {}
    if saved is None:
        raise Failure("ATTACH_REQUIRED")
    machine = local[saved]
    machine.url, machine.token = a.runtime_proxy_info.url, a.runtime_proxy_info.token
    if op == "restart":
        from colab_cli.runtime import ColabRuntime

        def persist(field, value):
            current = state.store.get(saved)
            if current and current.endpoint == a.endpoint:
                setattr(current, field, value)
                state.store.add(current)
        runtime = ColabRuntime(machine.url, machine.token, kernel_id=machine.kernel_id,
                               session_id=machine.session_id,
                               on_kernel_started=lambda kid: persist("kernel_id", kid),
                               on_session_started=lambda sid: persist("session_id", sid))
        try:
            runtime.restart()
        finally:
            runtime.stop()
    elif op == "mount":
        import mobile, mobile_drive
        mobile_drive.validate_path(req["path"])
        mobile_drive.operate(machine, "mount", req["path"], mobile.android)
    else:
        raise Failure("INVALID_OPERATION")
    return {}


def dispatch(req):
    if req["op"] == "notebook":
        import mobile_notebook
        return mobile_notebook.run(req)
    if req["op"] == "metrics":
        return hardware(req["id"], find(req["id"]).runtime_proxy_info)
    if req["op"] in ("list", "create", "stop", "restart", "attach", "mount"):
        with filelock.FileLock(str(Path.home() / ".sdk-session.lock"), timeout=30):
            return lifecycle(req)
    return remote(req["id"], req)


def run(as_proxy):
    def no_login(*args, **kwargs):
        raise LoginRequired()
    auth._run_remote_flow = no_login
    logging.disable(logging.CRITICAL)
    os.environ["COLAB_CLI_REQUEST_TIMEOUT"] = "30"
    if as_proxy:
        try:
            return proxy()
        except (Exception, SystemExit):
            return 1
    try:
        with contextlib.redirect_stdout(sys.stderr):
            result = dispatch(json.loads(sys.stdin.buffer.readline()))
        response = {"result": result}
    except Failure as exc:
        code = exc.args[0]
        response = {"error": code if isinstance(code, str) and re.fullmatch("[A-Z_]{1,40}", code)
                    else "REMOTE_ERROR"}
    except (Exception, SystemExit) as exc:
        response = {"error": error_code(exc)}
    print(json.dumps(response, allow_nan=False, separators=(",", ":")))
    return 0
