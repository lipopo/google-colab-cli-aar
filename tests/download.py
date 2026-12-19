"""Test the Android file adapter without contacting a real account."""
from types import SimpleNamespace
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch
import base64
import mobile
from colab_cli.contents import ContentsClient

mobile.install_download_adapter()
client = ContentsClient(SimpleNamespace(url="https://example.invalid",token="test"))
payload = b"print(12345)\r\n"
with TemporaryDirectory() as tmp:
    target=Path(tmp)/"file.py"
    with patch("requests.request") as request:
        response=request.return_value
        response.status_code=200
        response.json.return_value={"type":"file","format":"base64","content":base64.b64encode(payload).decode()}
        client.download("content/file.py",target)
        params=request.call_args.kwargs["params"]
        assert params["type"]=="file" and params["format"]=="base64"
        assert target.read_bytes()==payload
        response.json.return_value={"type":"notebook","format":"json","content":{}}
        try:
            client.download("content/file.py",target)
        except ValueError:
            pass
        else:
            raise AssertionError("unexpected conversion was accepted")
        assert target.read_bytes()==payload
print("Raw download regression passed")
