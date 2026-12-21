
# Appended to a self-contained helper and executed by the remote Python process.
import json
import sys


def send(value):
    print(json.dumps(value, allow_nan=False, separators=(",", ":")), flush=True)


def workspace(value):
    root = Path.cwd().resolve()
    raw = root / value
    if raw.is_symlink() or ".." in raw.parts:
        raise PermissionError()
    path = raw.resolve()
    if not path.is_relative_to(root):
        raise PermissionError()
    return path


def serve(request):
    if request["op"] == "prepare":
        return environment(request)
    if request["op"].startswith("git"):
        return github(request)
    if request["op"].startswith("hf"):
        return huggingface(request)
    if request["op"].startswith("file"):
        return files(request)
    if request["op"].startswith("job"):
        return jobs(request)
    if request["op"] == "metrics":
        return metrics()
    raise ValueError()


try:
    send({"result": serve(json.loads(sys.stdin.buffer.readline()))})
except TransferError as exc:
    send({"error": exc.args[0]})
except FileNotFoundError:
    send({"error": "NOT_FOUND"})
except FileExistsError:
    send({"error": "EXISTS"})
except PermissionError:
    send({"error": "PERMISSION"})
except ValueError:
    send({"error": "INVALID_ARGUMENT"})
except Exception:
    send({"error": "REMOTE_ERROR"})
