"""Check each artifact's actual ELF payload, not just its directory names."""
import hashlib
import io
import re
import struct
import subprocess
import tempfile
import zipfile
from pathlib import Path

MACHINES = {"arm64-v8a": 183, "armeabi-v7a": 40, "x86_64": 62, "x86": 3}
SYSTEM = {"libm.so", "libc.so", "libdl.so", "libz.so", "liblog.so", "libandroid.so"}
DIST = Path("dist")


def check_elf(abi, blobs):
    libraries = {Path(n).name for n in blobs} | SYSTEM
    assert {"libcolab.so", "libpython3.12.so", "libssh.so", "libssh-keygen.so"} <= libraries
    for prefix in ["_ssl.", "_rust.", "_zmq.", "_pydantic_core.", "_cffi_backend.", "rpds."]:
        assert any(n.startswith(prefix) for n in libraries), (abi, prefix)
    with tempfile.TemporaryDirectory() as d:
        files = []
        for i, (name, data) in enumerate(blobs.items()):
            assert data[:4] == b"\x7fELF" and struct.unpack_from("<H", data, 18)[0] == MACHINES[abi], name
            assert data[4] == (2 if "64" in abi else 1), name
            file = Path(d) / str(i)
            file.write_bytes(data)
            files.append(file)
        info = subprocess.check_output(["readelf", "-lWd", *files], text=True)
        needed = set(re.findall(r"Shared library: \[(.*?)\]", info))
        assert not needed - libraries, (abi, needed - libraries)
        interp = "/system/bin/linker" + ("64" if "64" in abi else "")
        assert set(re.findall(r"Requesting program interpreter: (.*?)\]", info)) == {interp}
        if "64" in abi:
            for chunk in info.split("File: ")[1:]:
                index = int(chunk.splitlines()[0].split("/")[-1])
                for line in chunk.splitlines():
                    if line.strip().startswith("LOAD "):
                        assert int(line.split()[-1], 16) >= 16384, (abi, list(blobs)[index], line)
    print(abi, len(blobs), "ELF files verified")


def check():
    with zipfile.ZipFile(DIST / "colab.aar") as universal, zipfile.ZipFile(DIST / "colab-demo.apk") as apk:
        common = universal.read("assets/colab/common.zip")
        with zipfile.ZipFile(io.BytesIO(common)) as shared:
            assert shared.testzip() is None
            assert shared.read("packages/mobile.py") == Path("lib/src/main/python/mobile.py").read_bytes()
            assert shared.read("packages/mobile_drive.py") == Path("lib/src/main/python/mobile_drive.py").read_bytes()
            assert "packages/colab_cli/oauth_config.json" in shared.namelist()
            assert not any(n.endswith(".so") for n in shared.namelist())
        for name in universal.namelist():
            if name.startswith(("jni/", "assets/")) and not name.endswith("/"):
                assert universal.read(name) == apk.read(name.replace("jni/", "lib/")), name
        for abi in MACHINES:
            with zipfile.ZipFile(DIST / f"colab-{abi}.aar") as aar:
                expected = {f"assets/colab/{n}" for n in ("common.zip", abi+".zip", abi+".sha256")}
                assert {n for n in aar.namelist() if n.startswith("assets/") and not n.endswith("/")} == expected
                assert {n.split("/")[1] for n in aar.namelist() if n.startswith("jni/") and n.endswith(".so")} == {abi}
                blobs = {}
                for name in aar.namelist():
                    if name.startswith(("jni/", "assets/")) and not name.endswith("/"):
                        assert aar.read(name) == universal.read(name)
                    if name.endswith(".so"):
                        blobs[name] = aar.read(name)
                raw = aar.read(f"assets/colab/{abi}.zip")
                digest = hashlib.sha256(hashlib.sha256(common).digest()+raw).hexdigest()
                assert digest == aar.read(f"assets/colab/{abi}.sha256").decode()
                with zipfile.ZipFile(io.BytesIO(raw)) as payload:
                    assert not set(shared.namelist()).intersection(payload.namelist())
                    assert payload.testzip() is None
                    for n in payload.namelist():
                        data = payload.read(n)
                        if data.startswith(b"\x7fELF"):
                            blobs[n] = data
                check_elf(abi, blobs)
    print("Universal AAR, four ABI AARs and Demo APK verified")


if __name__ == "__main__":
    check()
