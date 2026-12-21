"""Shared sender/receiver for bounded, resumable file transfers."""
import base64
import fcntl
import hashlib
import json
import os
from pathlib import Path

CHUNK = 256 * 1024


class TransferError(Exception):
    pass


def write_frame(stream, value):
    stream.write(json.dumps(value, allow_nan=False, separators=(",", ":")).encode() + b"\n")
    stream.flush()


def frame(stream):
    data = stream.readline(8 * 1024 * 1024)
    if not data.endswith(b"\n"):
        raise EOFError()
    obj = json.loads(data)
    if "error" in obj:
        raise TransferError(obj["error"])
    return obj


def digest(file, size):
    h = hashlib.sha256()
    while size:
        chunk = file.read(min(CHUNK, size))
        if not chunk:
            raise TransferError("SOURCE_CHANGED")
        size -= len(chunk)
        h.update(chunk)
    return h


def transmit(source, reader, writer, progress):
    with source.open("rb") as file:
        size = os.fstat(file.fileno()).st_size
        write_frame(writer, {"size": size})
        resume = frame(reader)
        offset = resume["offset"]
        if not 0 <= offset <= size:
            raise TransferError("OFFSET")
        h = digest(file, offset)
        if h.hexdigest() != resume["hash"]:
            file.seek(0)
            offset, h = 0, hashlib.sha256()
        write_frame(writer, {"offset": offset})
        progress(offset, size)
        while offset < size:
            block = file.read(min(CHUNK, size-offset))
            if not block:
                raise TransferError("SOURCE_CHANGED")
            h.update(block)
            write_frame(writer, {"chunk": base64.b64encode(block).decode()})
            offset += len(block)
            progress(offset, size)
        if file.read(1):
            raise TransferError("SOURCE_CHANGED")
        write_frame(writer, {"hash": h.hexdigest()})


def accept_file(target, reader, writer, progress, replace):
    size = frame(reader)["size"]
    if size < 0 or target.is_symlink():
        raise ValueError()
    if target.exists() and not replace:
        raise FileExistsError()
    if target.is_dir():
        raise ValueError()
    # Isolate staging names from ordinary user files, and serialize competing receivers.
    stage = target.parent / (".colab-part-" + hashlib.sha256(target.name.encode()).hexdigest())
    fd = os.open(stage, os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
    with os.fdopen(fd, "r+b") as file:
        fcntl.flock(file, fcntl.LOCK_EX | fcntl.LOCK_NB)
        if os.fstat(fd).st_nlink != 1 or not os.path.samestat(os.fstat(fd), stage.stat()):
            raise PermissionError()
        offset = min(size, os.fstat(fd).st_size)
        h = digest(file, offset)
        write_frame(writer, {"offset": offset, "hash": h.hexdigest()})
        confirmed = frame(reader)["offset"]
        if confirmed not in (0, offset):
            raise TransferError("OFFSET")
        if not confirmed:
            offset, h = 0, hashlib.sha256()
        file.seek(offset)
        file.truncate()
        progress(offset, size)
        while offset < size:
            block = base64.b64decode(frame(reader)["chunk"], validate=True)
            if not 0 < len(block) <= min(CHUNK, size-offset):
                raise TransferError("SIZE")
            file.write(block)
            h.update(block)
            offset += len(block)
            progress(offset, size)
        expected = frame(reader)["hash"]
        file.flush()
        os.fsync(fd)
        file.seek(0)
        if expected != h.hexdigest() or digest(file, size).hexdigest() != expected:
            raise TransferError("CHECKSUM")
        if not replace and target.exists():
            raise FileExistsError()
        stage.replace(target)
    return {"size": size, "sha256": expected}
