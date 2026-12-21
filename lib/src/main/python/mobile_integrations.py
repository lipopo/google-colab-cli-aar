
"""Remote integrations. Credentials are request-scoped and never included in URLs."""
import contextlib
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile


def github_url(repo):
    if not re.fullmatch(r"[A-Za-z0-9_-]+/[A-Za-z0-9_-][A-Za-z0-9_.-]*", repo):
        raise ValueError()
    return "https://github.com/" + repo.removesuffix(".git") + ".git"


def github(req):
    op = req["op"]
    path = workspace(req["path"])
    url = github_url(req["repo"])
    if path == Path.cwd():
        raise PermissionError()
    env = dict(os.environ, GIT_TERMINAL_PROMPT="0", GIT_CONFIG_NOSYSTEM="1",
               GIT_CONFIG_GLOBAL=os.devnull, GIT_ALLOW_PROTOCOL="https")
    with tempfile.TemporaryDirectory() as tmp:
        if req.get("token"):
            helper = Path(tmp) / "ask"
            helper.write_text("""#!/bin/sh
case "$1" in
  *Username*github.com*) echo x-access-token ;;
  *Password*github.com*) printf '%s\\n' "$COLAB_GIT_PASSWORD" ;;
  *) exit 1 ;;
esac
""")
            helper.chmod(0o700)
            env.update(GIT_ASKPASS=str(helper), COLAB_GIT_PASSWORD=req["token"], LC_ALL="C")

        def git(*args, cwd=path):
            try:
                return subprocess.check_output(["git", "-c", "credential.helper=", "-c", "core.hooksPath=/dev/null",
                                                "-c", "http.followRedirects=false", *args], cwd=cwd, env=env,
                                               stdin=subprocess.DEVNULL, stderr=subprocess.DEVNULL, text=True).strip()
            except subprocess.CalledProcessError:
                raise TransferError("GIT_FAILED")

        if op == "gitClone":
            if path.exists():
                raise FileExistsError()
            git("clone", "--", url, str(path), cwd=Path.cwd())
        else:
            if not (path / ".git").is_dir() or git("remote", "get-url", "origin") != url:
                raise TransferError("ORIGIN_MISMATCH")
            if op == "gitPull":
                git("pull", "--ff-only", url, git("symbolic-ref", "--short", "HEAD"))
            elif op == "gitPush":
                git("push", url, "HEAD:refs/heads/" + git("symbolic-ref", "--short", "HEAD"))
            elif op == "gitCommit":
                if not req["paths"]:
                    raise ValueError()
                git("--literal-pathspecs", "add", "--", *req["paths"])
                git("-c", "user.name=" + req["author"], "-c", "user.email=" + req["email"],
                    "--literal-pathspecs", "commit", "--only", "-m", req["message"], "--", *req["paths"])
            else:
                raise ValueError()
        return {"revision": git("rev-parse", "HEAD")}


def huggingface(req):
    try:
        from huggingface_hub import HfApi, snapshot_download
    except ImportError:
        raise TransferError("HUB_NOT_INSTALLED")
    token = req.get("token") or False
    api = HfApi(token=token)
    with contextlib.redirect_stdout(sys.stderr):
        if req["op"] == "hfWho":
            return {"name": api.whoami(token=token)["name"]}
        path = workspace(req["path"])
        if path == Path.cwd():
            raise PermissionError()
        if req["op"] == "hfDownload":
            snapshot_download(repo_id=req["repo"], repo_type=req["type"], revision=req.get("revision"),
                              local_dir=str(path), token=token)
        elif req["op"] == "hfUpload":
            if any(p.is_symlink() for p in path.rglob("*")):
                raise PermissionError()
            info = api.upload_folder(folder_path=str(path), repo_id=req["repo"], repo_type="model",
                                     token=token, ignore_patterns=[".cache/**", ".colab-part-*", "**/.colab-part-*"])
            return {"revision": info.oid}
        else:
            raise ValueError()
    return {}
