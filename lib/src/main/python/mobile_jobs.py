"""VM-side job registry. Only the supervisor signals its own child process group."""
import base64
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time


SUPERVISOR = r"""
import json, os, signal, subprocess, sys, time
from pathlib import Path
job = Path(sys.argv[1])
state = json.loads((job / 'state').read_text())

def save(status, code=None):
    state.update(status=status, updated=int(time.time()*1000), code=code)
    tmp = job / 'state.tmp'
    tmp.write_text(json.dumps(state))
    tmp.replace(job / 'state')

with (job / 'log').open('ab') as log:
    try:
        state['pid'] = os.getpid()
        state['start'] = Path('/proc/self/stat').read_text().rsplit(')',1)[1].split()[19]
        spec = json.load(sys.stdin)
        save('RUNNING')
        child = subprocess.Popen([sys.executable, '-u', spec['script'], *spec['args']],
            cwd=spec['cwd'], stdin=subprocess.DEVNULL, stdout=log, stderr=log,
            start_new_session=True, env=dict(os.environ, **spec['env']))
        cancelled = False
        while child.poll() is None:
            if (job / 'cancel').exists():
                cancelled = True
                try:
                    os.killpg(child.pid, signal.SIGTERM)
                    time.sleep(1)
                    os.killpg(child.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                break
            time.sleep(0.2)
        code = child.wait()
        save('CANCELLED' if cancelled else 'SUCCEEDED' if code == 0 else 'FAILED', code)
    except Exception as e:
        log.write((type(e).__name__+' during job launch'+chr(10)).encode())
        save('FAILED', 127)
"""


def status(job):
    try:
        state = json.loads((job / "state").read_text())
    except FileNotFoundError:
        return dict(id=job.name, status="UNKNOWN")
    pid, start = state.pop("pid", None), state.pop("start", None)
    if state["status"] == "RUNNING":
        try:
            stat = Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()
            if stat[19] != start or stat[0] == "Z":
                state["status"] = "UNKNOWN"
        except OSError:
            state["status"] = "UNKNOWN"
    elif state["status"] == "PENDING" and time.time()*1000 - state["updated"] > 30000:
        state["status"] = "UNKNOWN"
    return state


def jobs(req):
    root = Path.home() / ".colab-mobile-jobs"
    op = req["op"]
    if op == "jobList":
        return dict(jobs=[status(p) for p in sorted(root.glob("*")) if re.fullmatch("[a-f0-9]{32}", p.name)])
    if not re.fullmatch("[a-f0-9]{32}", req["job"]):
        raise ValueError()
    job = root / req["job"]
    if op == "jobSubmit":
        cwd = workspace(req.get("cwd", "."))
        script = workspace(req["script"])
        if not cwd.is_dir() or not script.is_file():
            raise FileNotFoundError()
        spec = dict(cwd=str(cwd), script=str(script), args=req.get("args", []), env=req.get("env", {}))
        # Exclusive creation prevents replay, even if the submitting phone lost its response.
        job.mkdir(mode=0o700, parents=True)
        now = int(time.time()*1000)
        (job / "state").write_text(json.dumps(dict(id=job.name, status="PENDING", created=now, updated=now)))
        (job / "log").touch()
        supervisor = subprocess.Popen([sys.executable, "-I", "-c", SUPERVISOR, str(job)],
                                      start_new_session=True, stdin=subprocess.PIPE,
                                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        with supervisor.stdin:
            supervisor.stdin.write(json.dumps(spec).encode())
    elif op == "jobLog":
        with (job / "log").open("rb") as log:
            log.seek(req["offset"])
            block = log.read(65536)
            return dict(offset=log.tell(), data=base64.b64encode(block).decode())
    elif op == "jobCancel":
        if status(job)["status"] in ("RUNNING", "PENDING"):
            (job / "cancel").touch()
    elif op != "jobStatus":
        raise ValueError()
    return status(job)
