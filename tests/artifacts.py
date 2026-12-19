from zipfile import ZipFile
from hashlib import sha256
from io import BytesIO

with ZipFile("dist/colab.aar") as aar, ZipFile("dist/colab-demo.apk") as apk:
    for name in aar.namelist():
        if not name.endswith("/") and name.startswith(("jni/", "assets/")):
            assert aar.read(name) == apk.read(name.replace("jni/", "lib/")), name
    data = aar.read("assets/colab.zip")
    assert sha256(data).hexdigest() == aar.read("assets/colab.sha256").decode()
    with ZipFile(BytesIO(data)) as z:
        assert z.testzip() is None
        assert "packages/colab_cli/oauth_config.json" in z.namelist()
        assert z.read("packages/mobile.py") == open("lib/mobile.py","rb").read()
print("AAR and APK assets/native libraries match. Embedded ZIP intact.")
