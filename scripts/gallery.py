"""Check Gallery references and assemble offline release downloads without signing keys."""
import json
import os
import re
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
os.chdir(ROOT)
DIST = Path("dist")


def files(folder):
    return sorted(p for p in Path(folder).rglob("*") if p.is_file() and "__pycache__" not in p.parts)


def archive(name, paths, extras=None):
    entries = {str(path): Path(path).read_bytes() for path in paths}
    entries.update(extras or {})
    with ZipFile(DIST / name, "w") as output:
        for path, data in sorted(entries.items()):
            assert not path.endswith((".jks", ".keystore", "local.properties", ".env")), path
            entry = ZipInfo(path)
            entry.create_system = 3
            entry.external_attr = (0o100755 if path == "gradlew" else 0o100644) << 16
            output.writestr(entry, data, ZIP_STORED if path.endswith(".aar") else ZIP_DEFLATED)
    with ZipFile(DIST / name) as result:
        assert result.testzip() is None


def main():
    gallery = json.loads(Path("gallery.json").read_text())
    tag = gallery["release"]
    assert re.fullmatch(r"v\d+\.\d+\.\d+", tag)
    if os.getenv("GITHUB_REF_TYPE") == "tag":
        assert tag == os.environ["GITHUB_REF_NAME"]
    assert gallery["schemaVersion"] == 1
    prefix = gallery["repository"] + "/releases/download/" + tag + "/"
    assert gallery["sdk"]["aar"] == prefix+"colab.aar"
    assert gallery["sdk"]["version"] in Path("SDK.md").read_text().splitlines()[0]
    readme = Path("README.md").read_text()
    assert "## App Gallery" in readme
    apps = {app["module"]: app for app in gallery["apps"]}
    assert len(apps) == len(gallery["apps"]) and {"demo", "monitor"} <= apps.keys()
    for module, app in apps.items():
        build = Path(module, "build.gradle").read_text()
        for key, field in (("applicationId", "id"), ("versionName", "version"), ("versionCode", "versionCode")):
            assert f"{key} {app[field]!r}" in build, key
        assert app["apk"] == prefix+f"colab-{module}.apk" and app["apk"] in readme
        assert app["source"] in readme and Path(app["guide"]).is_file()
        with ZipFile(DIST / f"colab-{module}.apk") as apk, ZipFile(DIST/"colab.aar") as aar:
            assert apk.testzip() is None
            for abi in gallery["platform"]["abis"]:
                assert f"lib/{abi}/libcolab.so" in apk.namelist()
            if module == "monitor":
                for name in aar.namelist():
                    if name.startswith(("jni/", "assets/")) and not name.endswith("/"):
                        assert apk.read(name.replace("jni/", "lib/")) == aar.read(name), name

    app = apps["monitor"]
    design = app["design"]
    assert app["source"] == prefix+"colab-monitor-src.zip"
    assert design["archive"] == prefix+"colab-gallery.zip"
    resources = ["gallery.json", app["icon"], design["prototype"], design["overview"], design["lowBalancePreview"]]
    charts = {item["id"] for item in design["charts"]}
    assert charts == {"consumption", "resources"}
    assert all(re.fullmatch("#[A-F0-9]{6}", color) for color in design["palette"].values())
    assert {w["id"] for w in app["widgets"]} == {"small","medium","large"}
    for widget in app["widgets"]:
        xml = Path("monitor/src/main/res/xml",widget["id"]+".xml").read_text()
        assert f'targetCellWidth="{widget["columns"]}"' in xml
        assert f'targetCellHeight="{widget["rows"]}"' in xml
        assert set(widget["charts"]) <= charts
        image = widget["preview"]
        assert image in readme and Path(image).read_bytes().startswith(b"\x89PNG\r\n\x1a\n")
        resources.append(image)
    archive("colab-gallery.zip", resources)
    settings = Path("settings.gradle").read_text().replace("include ':lib', ':demo'\n", "")
    archive("colab-monitor-src.zip", [
        "build.gradle", "gradle.properties", "gradlew", "gradlew.bat", "dist/colab.aar",
        ".gitignore", "monitor/build.gradle", "monitor/build.sh", "monitor/README.md",
        *files("gradle/wrapper"), *files("monitor/src")
    ], {"settings.gradle": settings.encode()})
    print(f"{tag} · {len(apps)} apps, {len(app['widgets'])} widgets, {len(charts)} charts verified")


if __name__ == "__main__":
    main()
