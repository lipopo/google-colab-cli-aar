"""One ordered Notebook run, retaining the CLI's kernel across invocations."""
import json
import os
import select
import sys
import threading
from pathlib import Path

import filelock
from colab_cli.common import state
from colab_cli.runtime import ColabRuntime
from mobile_sdk import Failure, find


def emit(event):
    print(json.dumps(event, allow_nan=False, separators=(",", ":")), file=sys.__stdout__, flush=True)


def execute(runtime, cells, notify, cancel):
    """Forward nbformat-compatible outputs from the upstream parent-filtered loop."""
    client = runtime.kernel_client
    busy, done = threading.Event(), threading.Event()
    failed_interrupt = threading.Event()

    def listen():
        while not done.wait(.08):
            if cancel():
                cancelled.set()
                while not done.is_set():
                    if busy.wait(.08):
                        if not done.is_set():
                            try:
                                client.interrupt(timeout=10)
                            except Exception:
                                failed_interrupt.set()
                        return
                return

    cancelled = threading.Event()
    watcher = threading.Thread(target=listen, daemon=True)
    watcher.start()
    size = 0
    try:
        for cell in cells:
            if cancelled.is_set():
                break
            index = cell["index"]
            notify(dict(event="start", index=index))
            error = False

            def send(kind, **values):
                nonlocal size
                event = dict(event=kind, index=index, **values)
                size += len(json.dumps(event))
                if size > 16 * 1024 * 1024:
                    raise Failure("OUTPUT_LIMIT")
                notify(event)

            def output(message):
                nonlocal error
                kind = message["header"]["msg_type"]
                c = message["content"]
                if kind == "status":
                    if c.get("execution_state") == "busy":
                        busy.set()
                    elif c.get("execution_state") == "idle":
                        busy.clear()
                elif kind == "execute_input":
                    busy.set()
                    send("count", count=c.get("execution_count"))
                elif kind == "clear_output":
                    send("clear", wait=c.get("wait", False))
                elif kind == "stream":
                    send("output", output=dict(output_type=kind, name=c["name"], text=c["text"]))
                elif kind == "error":
                    error = True
                    send("output", output=dict(output_type=kind, ename=c["ename"], evalue=c["evalue"],
                                               traceback=c.get("traceback", [])))
                elif kind in ("execute_result", "display_data", "update_display_data"):
                    out = dict(output_type="execute_result" if kind == "execute_result" else "display_data",
                               data=c["data"], metadata=c.get("metadata") or {})
                    if kind == "execute_result":
                        out["execution_count"] = c.get("execution_count")
                    send("update" if kind == "update_display_data" else "output", output=out,
                         display=(c.get("transient") or {}).get("display_id"))

            reply = runtime._execute_streaming(cell["source"], output, timeout=0)["content"]
            busy.clear()
            if reply.get("status") != "ok" and not error:
                output(dict(header={"msg_type": "error"}, content=dict(
                    ename=reply.get("ename", "ExecutionError"), evalue=reply.get("evalue", "Aborted"),
                    traceback=reply.get("traceback", []))))
            send("end", count=reply.get("execution_count"), failed=error)
            if error or cancelled.is_set():
                break
    finally:
        done.set()
        watcher.join(11)
    if failed_interrupt.is_set():
        raise Failure("INTERRUPT_FAILED")
    return {"interrupted": cancelled.is_set()}


def run(req):
    sid = req["id"]
    assignment = find(sid)
    lock = filelock.FileLock(str(Path.home() / (".notebook-" + sid + ".lock")), timeout=0)
    try:
        lock.acquire()
    except filelock.Timeout:
        raise Failure("NOTEBOOK_BUSY")
    try:
        machine = next((s for s in state.store.list().values() if s.endpoint == assignment.endpoint), None)
        if not machine:
            raise Failure("ATTACH_REQUIRED")

        def persist(key, value):
            current = state.store.get(machine.name)
            if current and current.endpoint == assignment.endpoint:
                setattr(current, key, value)
                state.store.add(current)

        def cancel():
            return bool(select.select([sys.stdin], [], [], 0)[0]) and os.read(sys.stdin.fileno(), 1) == b"!"

        info = assignment.runtime_proxy_info
        runtime = ColabRuntime(info.url, info.token, kernel_id=machine.kernel_id, session_id=machine.session_id,
                               on_kernel_started=lambda value: persist("kernel_id", value),
                               on_session_started=lambda value: persist("session_id", value))
        try:
            return execute(runtime, req["cells"], emit, cancel)
        finally:
            runtime.stop()
    finally:
        lock.release()
