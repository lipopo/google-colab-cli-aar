"""Verified Drive operations on an Android-selected Colab runtime."""
import json
import re
import uuid
from enum import Enum
from typing import Optional
from urllib.parse import urlsplit

import click
import typer

from colab_cli.commands import automation, session
from colab_cli.common import state
from colab_cli.runtime import ColabRuntime


class Action(str, Enum):
    mount = "mount"
    status = "status"
    unmount = "unmount"
    remount = "remount"
    create = "create"


def validate_path(path):
    # The Colab Drive implementation also interpolates mountpoints in shell commands.
    if not re.fullmatch(r"/content/(?:[A-Za-z0-9_-][A-Za-z0-9_.-]*/)*[A-Za-z0-9_-][A-Za-z0-9_.-]*", path):
        raise click.ClickException("请选择 /content 下的目录，路径仅允许英文、数字、点、下划线和短横线。")


def propagate(endpoint, android):
    """Match upstream dfs_ephemeral, pausing for Android consent instead of /dev/tty."""
    client = state.client
    url = f"{client.colab_domain}/tun/m/credentials-propagation/{endpoint}"
    params = dict(authuser="0", authtype="dfs_ephemeral", version="2",
                  dryrun="true", propagate="true", record="false")

    def request(method, challenge=False, **kwargs):
        response = client.session.request(method, url, params=params.copy(),
                                          timeout=30, allow_redirects=False, **kwargs)
        data = automation._parse_propagation_response(response)
        if response.status_code != 200 and not (challenge and data.get("unauthorized_redirect_uri")):
            raise click.ClickException(f"Drive 授权请求失败 (HTTP {response.status_code})。")
        return data

    typer.echo("[Drive] 检查 Google Drive 授权…")
    token = request("GET").get("token")
    if not token:
        raise click.ClickException("无法获取 Drive 授权请求令牌。")
    options = dict(headers={"x-goog-colab-token": token}, files={"file_id": (None, "empty.ipynb")})
    dry = request("POST", challenge=True, **options)
    if dry.get("success") is not True:
        url_to_open = dry.get("unauthorized_redirect_uri") or ""
        parsed = urlsplit(url_to_open)
        if (parsed.scheme != "https" or parsed.hostname not in
                {"accounts.google.com", "colab.research.google.com", "drive.google.com"}
                or parsed.username is not None or parsed.port not in (None, 443)):
            raise click.ClickException("Drive 未返回受支持的 Google 授权地址。")
        typer.echo("[Drive] 等待浏览器授权，请返回应用确认。")
        if android("drive-consent", url_to_open) != "ok":
            raise click.ClickException("已取消 Google Drive 授权。")
    typer.echo("[Drive] 正在向当前运行时传递授权…")
    params["dryrun"] = "false"
    if request("POST", **options).get("success") is not True:
        raise click.ClickException("Drive 授权未通过，请确认浏览器与 Colab 使用同一账号。")


def remote_code(action, path, marker):
    # Execute in a private namespace so helper names do not replace notebook variables.
    source = f"""
import os
from google.colab import drive
path = {path!r}
action = {action!r}
def mounted():
    with open('/proc/self/mounts') as table:
        locations = [row.split()[1] for row in table if row.split()[2].startswith('fuse.drive')]
    if any(location != path for location in locations):
        raise RuntimeError('Drive mounted elsewhere')
    return path in locations

active = mounted()
if active and action in ('unmount', 'remount'):
    drive.flush_and_unmount(timeout_ms=120000)
    if mounted():
        raise RuntimeError('Drive still mounted')
    active = False
if not active and action in ('mount', 'remount'):
    if os.path.realpath(path) != path:
        raise RuntimeError('Invalid mountpoint')
    drive.mount(path, timeout_ms=240000)
    active = mounted()
if active and not any(os.path.isdir(os.path.join(path, name)) for name in ('MyDrive', 'My Drive')):
    raise RuntimeError('Drive root unavailable')
print({marker!r} + ('mounted' if active else 'unmounted'))
"""
    return f"exec({source!r}, {{}})"


def operate(s, action, path, android):
    # Never keep a Jupyter request alive while the app is backgrounded for
    # consent. Verify first so already-mounted sessions need no new grant.
    if action in ("mount", "remount"):
        if execute(s, "status", path) and action == "mount":
            return True
        try:
            propagate(s.endpoint, android)
        except click.ClickException:
            raise
        except Exception as exc:
            raise click.ClickException(f"Drive 授权通信失败 ({type(exc).__name__})。") from None
        typer.echo("[Drive] 授权已传递，正在连接内核。")
    try:
        return execute(s, action, path)
    except LostConnection as exc:
        if action == "status":
            raise
        # The operation may have finished after the socket was closed.
        # Never replay a mutating command or infer a successful remount.
        typer.echo("[Drive] 内核连接中断，正在重新检查云端状态…")
        active = execute(s, "status", path)
        if action == "remount" or active != (action == "mount"):
            raise exc
        return active


class LostConnection(click.ClickException):
    pass


def execute(s, action, path):
    def persist(field, value):
        setattr(s, field, value)
        current = state.store.get(s.name)
        if current and current.endpoint == s.endpoint:
            setattr(current, field, value)
            state.store.add(current)

    runtime = ColabRuntime(s.url, s.token, kernel_id=s.kernel_id, session_id=s.session_id,
                           on_kernel_started=lambda kid: persist("kernel_id", kid),
                           on_session_started=lambda sid: persist("session_id", sid))
    mounting = action in ("mount", "remount")
    stage = {"status": "检查挂载状态", "mount": "挂载", "unmount": "同步卸载",
             "remount": "重新挂载"}[action]
    typer.echo(f"[Drive] {stage}…")
    failures = []

    def hook(msg, ws):
        if msg.get("content", {}).get("request", {}).get("authType") != "dfs_ephemeral":
            return False
        # The endpoint has acknowledged propagation before this kernel was
        # asked to mount. Only the protocol acknowledgement remains.
        try:
            if not mounting:
                raise ValueError("Unexpected Drive request")
            automation._send_colab_reply(ws, msg, msg["metadata"]["colab_msg_id"])
        except Exception:
            failures.append(click.ClickException("无法将 Drive 授权结果发送到内核。"))
            ws.connection_ready.clear()
        return True

    runtime.colab_request_hook = hook
    marker = "drive-" + uuid.uuid4().hex + "="
    try:
        outputs = runtime.execute_code(remote_code(action, path, marker),
                                       allow_stdin=mounting, stdin_hook=lambda _: "",
                                       timeout=60 if action == "status" else 600)
    except Exception as exc:
        if failures:
            raise failures[0]
        if str(exc) == "Connection was lost.":
            raise LostConnection(f"Drive {stage}时 WebSocket 连接断开。") from None
        if str(exc) in ("Kernel dead before the code finished.",
                        "Kernel restarting before the code finished."):
            raise click.ClickException(f"Drive {stage}时云端内核已停止或正在重启。") from None
        raise click.ClickException(f"Drive {stage}中断 ({type(exc).__name__})，请检查会话。") from None
    finally:
        runtime.stop()
    if failures:
        raise failures[0]
    for out in outputs:
        if out.get("output_type") == "error":
            if out.get("evalue") == "Drive mounted elsewhere":
                raise click.ClickException("Drive 已挂载在其他目录，请用 --path 指定原目录。")
            reason = {
                "Drive still mounted": "同步后仍未卸载",
                "Invalid mountpoint": "挂载点包含符号链接",
                "Drive root unavailable": "无法访问个人云盘目录",
                "Mountpoint must not already contain files": "挂载目录非空",
                "mount failed": "云端 DriveFS 启动失败",
            }.get(out.get("evalue"), "请检查挂载目录、权限和运行时")
            raise click.ClickException(f"Drive {stage}失败，{reason}。")
    lines = "".join(out.get("text", "") for out in outputs if out.get("name") == "stdout").splitlines()
    if marker + "mounted" in lines:
        active = True
    elif marker + "unmounted" in lines:
        active = False
    else:
        raise click.ClickException("未收到云端 Drive 状态，无法确认操作结果。")
    if action != "status" and active != (action != "unmount"):
        raise click.ClickException("云端 Drive 状态与预期不符。")
    return active


def perform(action, name, path, android):
    validate_path(path)
    created = action == "create"
    if created:
        if not name or not re.fullmatch(r"[A-Za-z0-9_-][A-Za-z0-9_.-]*", name):
            raise click.ClickException("创建会话需要指定安全的会话名 (-s)。")
        if state.store.get(name):
            raise click.ClickException("该会话名已存在，请选择其他名称。")
    elif name is None:
        sessions, _ = state.sync_sessions()
        names = sorted(sessions)
        if not names and action != "mount":
            raise click.ClickException("没有可管理的本地会话。")
        reply = android("drive-select", json.dumps([action, names]))
        if not reply.isdigit() or int(reply) >= max(1, len(names)):
            raise click.ClickException("已取消 Drive 操作。")
        if names:
            name = names[int(reply)]
        else:
            name = "drive-" + uuid.uuid4().hex[:10]
            created = True
    if created:
        session.new(session=name)
        action = "mount"
    typer.echo(f"[Drive] {name} · {path}")
    try:
        s = state.get_session(name)
        active = operate(s, action, path, android)
    except BaseException:
        if created:
            try:
                session.stop(session=name)
            except (Exception, SystemExit):
                typer.echo(f"请检查新建会话并按需运行 stop -s {name}", err=True)
        raise
    typer.echo("Google Drive 已挂载" if active else "Google Drive 未挂载")
    if action == "status" and not active:
        raise typer.Exit(3)


def register(app, android):
    @app.command(name="drive")
    def drive(action: Action, session: Optional[str] = typer.Option(None, "-s", "--session"),
              path: str = typer.Option("/content/drive", "--path")):
        """Manage Google Drive on a Colab runtime. 'create' starts a new CPU runtime."""
        perform(action.value, session, path, android)
