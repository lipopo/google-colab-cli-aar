"""One bounded JSON control stream per SSH command. No user parameters on argv."""
import os
from pathlib import Path
import signal
import subprocess
import sys
import threading

from mobile_transfer import TransferError, write_frame, frame, transmit, accept_file


def exchange(args, env, request, progress=None):
    from mobile_sdk import Failure
    op = request["op"]
    module = "jobs" if op.startswith("job") else "files" if op.startswith("file") else "metrics"
    if op.startswith(("git", "hf")):
        module = "integrations"
    elif op == "prepare":
        module = "environment"
    request = request.copy()
    local = request.pop("local", None)
    source = Path(__file__).with_name("mobile_transfer.py").read_text()
    source += Path(__file__).with_name("mobile_" + module + ".py").read_text()
    source += Path(__file__).with_name("mobile_worker.py").read_text()
    def progress_default(done, size):
        write_frame(sys.__stdout__.buffer, {"done": done, "size": size})
    progress = progress or progress_default
    with subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                          env=env, start_new_session=True) as proc:
        def abort():
            try:
                os.killpg(proc.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
        timeout = 3600 if op in ("fileUpload", "fileDownload", "prepare") or module=="integrations" else 60
        timer = threading.Timer(45 if module == "metrics" else timeout, abort)
        timer.daemon = True
        timer.start()
        try:
            write_frame(proc.stdin, source)
            write_frame(proc.stdin, request)
            if op == "fileUpload":
                transmit(Path(local), proc.stdout, proc.stdin, progress)
            elif op == "fileDownload":
                result = accept_file(Path(local), proc.stdout, proc.stdin, progress, request["replace"])
                frame(proc.stdout)
                return result
            return frame(proc.stdout)["result"]
        except TransferError as exc:
            raise Failure(exc.args[0])
        except FileExistsError:
            raise Failure("EXISTS")
        finally:
            timer.cancel()
            try:
                proc.stdin.close()
            except BrokenPipeError:
                pass
            if proc.poll() is None:
                try:
                    proc.wait(2)
                except subprocess.TimeoutExpired:
                    abort()
