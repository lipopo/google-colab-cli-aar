
import importlib.metadata
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys


def environment(req):
    def run(cmd):
        try:
            subprocess.run(cmd, cwd=cwd, env=env, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                           stderr=subprocess.DEVNULL, check=True, timeout=3000)
        except (subprocess.SubprocessError, OSError):
            raise TransferError("STEP_FAILED")

    cwd = workspace(req["cwd"])
    op = req["step"]
    env = dict(os.environ, **req.get("env", {}))
    if op == "DIRECTORY":
        cwd.mkdir(parents=True, exist_ok=True)
    elif op == "SYSTEM":
        packages = req["packages"]
        if not all(re.fullmatch("[a-z0-9][a-z0-9+.-]*", p) for p in packages):
            raise ValueError()
        env["DEBIAN_FRONTEND"] = "noninteractive"
        run(["apt-get", "install", "-y", "--no-remove", *packages])
    elif op == "PYTHON":
        packages = req["packages"]
        if not all(re.fullmatch(r"[A-Za-z0-9][a-zA-Z0-9_.+,!=~<>-]*", p) for p in packages):
            raise ValueError()
        cmd = [sys.executable, "-m", "pip", "install", "--disable-pip-version-check", *packages]
        if req.get("requirements"):
            cmd.extend(["-r", str(workspace(req["requirements"]))])
        run(cmd)
    elif op == "INIT":
        run([sys.executable, str(workspace(req["script"]))])
    elif op == "CHECK":
        versions = {}
        for package in ("torch", "tensorflow", "huggingface_hub", "nvidia-cuda-runtime-cu12"):
            try:
                versions[package] = importlib.metadata.version(package)
            except importlib.metadata.PackageNotFoundError:
                pass
        return dict(python=sys.version.split()[0], versions=versions, nvcc=bool(shutil.which("nvcc")),
                    nvidiaSmi=bool(shutil.which("nvidia-smi")))
    else:
        raise ValueError()
    return {}
