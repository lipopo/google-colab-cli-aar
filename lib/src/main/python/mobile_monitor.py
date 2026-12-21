"""One non-interactive, sample. Scheduling belongs to the Android host."""
import base64
import hashlib
import json
import logging
import os
import re
from concurrent.futures import ThreadPoolExecutor
from urllib.parse import quote

import requests
import typer
from colab_cli import auth
from colab_cli.common import state


class LoginRequired(Exception):
    pass


def error_code(exc):
    status = getattr(getattr(exc, "response", None), "status_code", None)
    if isinstance(exc, (LoginRequired, SystemExit)) or status == 401:
        return "AUTH_REQUIRED"
    if isinstance(exc, requests.Timeout):
        return "TIMEOUT"
    if isinstance(exc, requests.ConnectionError):
        return "NETWORK"
    if status == 429:
        return "RATE_LIMIT"
    return "UNAVAILABLE"


def probe(info):
    """Read the runtime's mount table, then stat Drive roots without listing files."""
    def contents(path, **params):
        response = requests.get(
            info.url.rstrip("/") + "/api/contents/" + quote(path.lstrip("/"), safe="/"),
            params={"authuser": "0", "colab-runtime-proxy-token": info.token, **params},
            timeout=(4, 6), allow_redirects=False)
        if response.status_code != 200:
            response.raise_for_status()
            raise ValueError("Unexpected response")
        return response.json()

    table = contents("proc/self/mounts", type="file", format="base64", content="1")
    if table.get("type") != "file" or table.get("format") != "base64":
        raise ValueError("No mount table")
    rows = [line.split() for line in base64.b64decode(table["content"]).decode().splitlines()]
    if not rows or any(len(row) < 6 for row in rows) or not any(row[1] == "/" for row in rows):
        raise ValueError("Incomplete mount table")
    mounts = [row[1] for row in rows if row[2].startswith("fuse.drive")]
    if not mounts:
        return "UNMOUNTED", None
    if (len(mounts) != 1 or not re.fullmatch(r"/[\w./-]+", mounts[0])
            or ".." in mounts[0].split("/")):
        raise ValueError("Ambiguous mount")
    for name in ("MyDrive", "My Drive"):
        try:
            if contents(mounts[0] + "/" + name, content="0").get("type") == "directory":
                return "MOUNTED", mounts[0]
        except requests.HTTPError as exc:
            if exc.response.status_code != 404:
                raise
    return "UNAVAILABLE", mounts[0]


def identifier(endpoint):
    return hashlib.sha256(endpoint.encode()).hexdigest()[:16]


def sample(metrics=False, only=""):
    data = {"usage": None, "sessions": [], "usageError": None, "sessionsError": None}
    try:
        client = state.client
    except (Exception, SystemExit) as exc:
        data["usageError"] = data["sessionsError"] = error_code(exc)
        return data
    try:
        usage = client.get_consumption_user_info()
        data["usage"] = dict(balance=usage.paid_compute_units_balance,
                             hourly=usage.consumption_rate_hourly, count=usage.assignments_count)
    except Exception as exc:
        data["usageError"] = error_code(exc)
    try:
        assignments = client.list_assignments()
    except Exception as exc:
        data["sessionsError"] = error_code(exc)
        return data
    if only:
        assignments = [a for a in assignments if identifier(a.endpoint) == only]
    if not assignments:
        return data
    try:
        local = {s.endpoint: s for s in state.store.list().values()}
    except (OSError, ValueError):
        # A broken or concurrently updated cache must not hide live VMs.
        local = {}

    def describe(assignment):
        sid = identifier(assignment.endpoint)
        session = local.get(assignment.endpoint)
        item = dict(id=sid, name=session.name if session else None,
                    variant=assignment.variant.name, accelerator=assignment.accelerator.value,
                    shape=assignment.machine_shape.name, busy=bool(session.running) if session else None,
                    drive="UNKNOWN", path=None, driveError=None)
        try:
            item["drive"], item["path"] = probe(assignment.runtime_proxy_info)
        except Exception as exc:
            item["driveError"] = error_code(exc)
        if metrics and session:
            from mobile_sdk import hardware
            try:
                item["metrics"] = hardware(sid, assignment.runtime_proxy_info)
            except Exception as exc:
                item["metricsError"] = error_code(exc)
        return item

    # Limit simultaneous requests while keeping a slow VM from blocking
    # every other status probe. map preserves the server's session order.
    with ThreadPoolExecutor(max_workers=4) as pool:
        data["sessions"] = list(pool.map(describe, assignments))
    return data


def snapshot(metrics: bool = False, only: str = ""):
    """Print account usage, active sessions and Drive status as JSON without prompting. --metrics runs a separate SSH probe on named sessions."""
    def no_login(*args, **kwargs):
        raise LoginRequired()

    # This command runs in its own process. Do not log server responses or
    # launch a browser from a background refresh.
    flow = auth._run_remote_flow
    level = logging.root.manager.disable
    timeout = os.environ.get("COLAB_CLI_REQUEST_TIMEOUT")
    try:
        auth._run_remote_flow = no_login
        logging.disable(logging.CRITICAL)
        os.environ["COLAB_CLI_REQUEST_TIMEOUT"] = "10"
        typer.echo(json.dumps(sample(metrics, only), allow_nan=False, separators=(",", ":")))
    finally:
        auth._run_remote_flow = flow
        logging.disable(level)
        if timeout is None:
            os.environ.pop("COLAB_CLI_REQUEST_TIMEOUT", None)
        else:
            os.environ["COLAB_CLI_REQUEST_TIMEOUT"] = timeout
