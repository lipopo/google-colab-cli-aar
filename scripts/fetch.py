"""Fetch pinned Android native wheels and Termux packages for each ABI."""
import concurrent.futures
import hashlib
import json
import subprocess
import zipfile
from pathlib import Path

LOCK = json.loads(Path("scripts/native.lock.json").read_text())


def fetch(job):
    abi, url, digest = job
    target = Path("tools/download") / abi / url.split("/")[-1]
    target.parent.mkdir(parents=True, exist_ok=True)
    if not target.exists() or hashlib.sha256(target.read_bytes()).hexdigest() != digest:
        subprocess.run(["curl", "--http1.1", "--retry", "3", "--max-time", "90",
                        "-fsSL", url, "-o", target], check=True)
    if hashlib.sha256(target.read_bytes()).hexdigest() != digest:
        raise ValueError(f"Checksum mismatch: {target}")
    return abi, target


with concurrent.futures.ThreadPoolExecutor(8) as pool:
    jobs = [(abi, url, sha) for abi, assets in LOCK.items() for url, sha in assets.items()]
    for abi, path in pool.map(fetch, jobs):
        root = Path("tools/native") / abi
        if path.suffix == ".deb":
            subprocess.run(["dpkg-deb", "-x", path, root], check=True)
        else:
            with zipfile.ZipFile(path) as wheel:
                wheel.extractall(root / "site")
