
import base64
import os
from pathlib import Path
import shutil
import sys
import tempfile
import zipfile


def entries(path, pattern):
    result = []
    for p in path.rglob("*") if pattern else path.iterdir():
        if p.is_symlink() or p.name.startswith(".colab-part-"):
            continue
        if pattern and not p.match(pattern):
            continue
        result.append(dict(path=str(p.relative_to(Path.cwd())), name=p.name, directory=p.is_dir(),
                           size=p.stat().st_size, modified=p.stat().st_mtime_ns // 1000000))
        if len(result) > 5000:
            raise TransferError("TOO_MANY_FILES")
    return dict(files=sorted(result, key=lambda item: item["path"]))


def archive(src, dst, unzip):
    if dst.exists():
        raise FileExistsError()
    if dst.is_relative_to(src):
        raise ValueError()
    with tempfile.TemporaryDirectory(dir=dst.parent) as tmp:
        temp = Path(tmp) / "data"
        if unzip:
            temp.mkdir()
            with zipfile.ZipFile(src) as z:
                for info in z.infolist():
                    path = (temp / info.filename).resolve()
                    if not path.is_relative_to(temp):
                        raise PermissionError()
                    if info.is_dir():
                        path.mkdir(parents=True, exist_ok=True)
                    else:
                        path.parent.mkdir(parents=True, exist_ok=True)
                        with z.open(info) as f, path.open("xb") as out:
                            shutil.copyfileobj(f, out)
        else:
            with zipfile.ZipFile(temp, "x", zipfile.ZIP_DEFLATED) as z:
                for p in src.rglob("*") if src.is_dir() else [src]:
                    if not p.is_symlink() and not p.name.startswith(".colab-part-"):
                        z.write(p, p.relative_to(src) if src.is_dir() else p.name)
        temp.rename(dst)


def files(req):
    op = req["op"]
    p = workspace(req["path"])
    if op == "fileList":
        return entries(p, req.get("pattern"))
    if p == Path.cwd():
        raise PermissionError()
    if op == "fileUpload":
        return accept_file(p, sys.stdin.buffer, sys.stdout.buffer, lambda *_: None, req["replace"])
    if op == "fileDownload":
        transmit(p, sys.stdin.buffer, sys.stdout.buffer, lambda *_: None)
    elif op == "fileMkdir":
        p.mkdir(parents=True, exist_ok=True)
    elif op == "fileDelete":
        p.rmdir() if p.is_dir() else p.unlink()
    elif op == "fileRename":
        dst = workspace(req["target"])
        if dst.exists():
            raise FileExistsError()
        p.rename(dst)
    elif op == "fileRead":
        with p.open("rb") as f:
            raw = f.read(1024*1024+1)
            if len(raw) > 1024*1024:
                raise TransferError("TOO_LARGE")
            return dict(text=raw.decode())
    elif op == "fileWrite":
        data = req["text"].encode()
        if len(data) > 1024*1024:
            raise TransferError("TOO_LARGE")
        with p.open("wb" if req["replace"] else "xb") as f:
            f.write(data)
    elif op in ("fileZip", "fileUnzip"):
        archive(p, workspace(req["target"]), op == "fileUnzip")
    else:
        raise ValueError()
    return {}
