"""Generate common assets once and isolate native code by Android ABI."""
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
from pathlib import Path
import json
import os
import shutil
import subprocess
import zipfile

TOOLS = Path("tools")
OUT = Path("lib/build/runtime")
ABIS = list(json.loads(Path("scripts/native.lock.json").read_text()))
STDLIB = Path("lib/python3.12")
OBJCOPY = os.getenv("LLVM_OBJCOPY") or shutil.which("llvm-objcopy") or "tools/llvm/usr/bin/llvm-objcopy-19"
SKIP = {"__pycache__", "test", "tests", "idlelib", "tkinter", "ensurepip", "turtledemo",
        "site-packages", "config-3.12", "bin", "opt"}
SSH_LIBS = """android-support crypto.so.4 ldns gssapi_krb5.so.2 z.so.1 ssl.so.4 krb5.so.3
              k5crypto.so.3 com_err.so.3 krb5support.so.0 android-glob resolv_wrapper""".split()


def python_root(abi):
    return TOOLS / "forge" / abi / "python-3.12.13"


def add(z, name, data):
    entry = zipfile.ZipInfo(str(name))
    entry.external_attr = 0o100644 << 16
    z.writestr(entry, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=6)


def tree(z, src, dest):
    if not src.is_dir():
        raise FileNotFoundError(f"{src} missing. Run bash bootstrap.sh first")
    for path in sorted(src.rglob("*")):
        rel = path.relative_to(src)
        if (not path.is_file() or SKIP.intersection(rel.parts)
                or path.suffix in {".pyc", ".a", ".o"}):
            continue
        if path.read_bytes()[:4] == b"\x7fELF":
            raise ValueError(f"Native code in shared assets: {path}")
        add(z, Path(dest) / rel, path.read_bytes())


def assets(variant):
    path = OUT / variant / "assets/colab"
    path.mkdir(parents=True, exist_ok=True)
    return path / (variant + ".zip")


def shared():
    dest = assets("common")
    with zipfile.ZipFile(dest, "w") as z:
        tree(z, TOOLS / "pure", "packages")
        tree(z, TOOLS / "tornado-6.6.1/tornado", "packages/tornado")
        add(z, "licenses/tornado", (TOOLS / "tornado-6.6.1/LICENSE").read_bytes())
        tree(z, TOOLS / "kernel/jupyter_kernel_client", "packages/jupyter_kernel_client")
        tree(z, Path("upstream/src/colab_cli"), "packages/colab_cli")
        for name in ["README.md", "skills/colab-operator/SKILL.md", "LICENSE"]:
            add(z, "packages/colab_cli/" + Path(name).name, (Path("upstream") / name).read_bytes())
        add(z, "packages/jupyter_kernel_client/LICENSE", (TOOLS / "kernel/LICENSE").read_bytes())
        add(z, "packages/google_colab_cli-0.7.1+8ba63ff.dist-info/METADATA",
            b"Metadata-Version: 2.1\nName: google-colab-cli\nVersion: 0.7.1+8ba63ff\n")
        add(z, "packages/mobile.py", Path("lib/src/main/python/mobile.py").read_bytes())
        add(z, "packages/mobile_drive.py", Path("lib/src/main/python/mobile_drive.py").read_bytes())
        std = python_root(ABIS[0]) / STDLIB
        for file in sorted(std.rglob("*")):
            rel = file.relative_to(std)
            if (file.is_file() and not SKIP.intersection(rel.parts)
                    and "lib-dynload" not in rel.parts and not file.name.startswith("_sysconfigdata")
                    and file.suffix not in {".pyc",".a",".o"}):
                add(z, STDLIB / rel, file.read_bytes())
    return sha256(dest.read_bytes()).digest()


def generate(abi):
    subprocess.run(["bash", "native.sh", abi], check=True)
    native = TOOLS / "native" / abi
    prefix = native / "data/data/com.termux/files/usr"
    jni = OUT / abi / "jniLibs" / abi
    for name in ["ssh", "ssh-keygen"]:
        shutil.copy(prefix / "bin" / name, jni / ("lib" + name + ".so"))
    for path in jni.glob("*.so"):
        subprocess.run([OBJCOPY, "--strip-unneeded", path], check=True)
    dest = assets(abi)
    std = python_root(abi) / STDLIB
    with zipfile.ZipFile(dest, "w") as z:
        for f in sorted((std / "lib-dynload").glob("*.so")):
            if f.name.startswith("_test") or "_test." in f.name:
                continue
            stripped = OUT / abi / "stripped.so"
            subprocess.run([OBJCOPY, "--strip-unneeded", f, stripped], check=True)
            add(z, STDLIB / "lib-dynload" / f.name, stripped.read_bytes())
        for f in std.glob("_sysconfigdata*.py"):
            add(z, STDLIB / f.name, f.read_bytes())
        site = native / "site"
        for f in sorted(site.rglob("*")):
            if f.is_file() and not SKIP.intersection(f.relative_to(site).parts):
                add(z, Path("packages") / f.relative_to(site), f.read_bytes())
        add(z, "ssh/libc++_shared.so", (site / "opt/lib/libc++_shared.so").read_bytes())
        for lib in SSH_LIBS:
            name = "lib" + lib + ("" if ".so" in lib else ".so")
            add(z, "ssh/" + name, (prefix / "lib" / name).read_bytes())
        if abi == "x86":
            add(z, "licenses/compiler-rt", (TOOLS / "llvm-license.txt").read_bytes())
        tree(z, prefix / "share/doc", "licenses/termux")
    digest = sha256(common_hash + dest.read_bytes()).hexdigest()
    dest.with_suffix(".sha256").write_text(digest)
    print(abi, digest)


if __name__ == "__main__":
    if OUT.exists():
        shutil.rmtree(OUT)
    common_hash = shared()
    with ThreadPoolExecutor(4) as pool:
        list(pool.map(generate, ABIS))
