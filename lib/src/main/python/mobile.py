"""Android adapters loaded in a fresh CPython process for each command."""
import os
import socket
import sys
import subprocess
import webbrowser
from pathlib import Path

os.umask(0o077)


def android(action, value=""):
    with socket.socket(socket.AF_UNIX) as channel:
        channel.connect("\0" + os.environ["COLAB_BRIDGE"])
        channel.sendall(action.encode() + b"\n" + value.encode())
        channel.shutdown(socket.SHUT_WR)
        data = channel.makefile("rb").read()
        if not data.startswith(b"+"):
            raise RuntimeError("Android bridge failed or request cancelled")
        return data[1:].decode()


def browser(url, *args, **kwargs):
    return android("browse", url) == "ok"


def edit(*args, filename=None, **kwargs):
    android("edit", filename)


def install_download_adapter():
    # Colab can represent .py as Notebook JSON. Request the underlying
    # bytes for all downloads, including temporary files opened by edit.
    from colab_cli.contents import ContentsClient

    original = ContentsClient._request

    def request(self, method, path, params=None, json_data=None):
        downloading = method == "GET" and params == {"content": "1"}
        if downloading:
            params = dict(params, type="file", format="base64")
        data = original(self, method, path, params=params, json_data=json_data)
        if downloading and data.get("type") != "directory" and data.get("format") != "base64":
            raise ValueError("Colab did not return the original file bytes")
        return data

    ContentsClient._request = request


def main():
    adc = Path.cwd() / "application_default_credentials.json"
    if adc.is_file():
        os.environ["GOOGLE_APPLICATION_CREDENTIALS"] = str(adc)
    import click
    import keyring
    from keyring.backend import KeyringBackend
    from keyring.errors import PasswordDeleteError
    from colab_cli import auth, auto_update, cli
    from colab_cli.commands import execution, ssh

    class AndroidKeyring(KeyringBackend):
        priority = 1

        def get_password(self, service, username):
            return android("get") or None

        def set_password(self, service, username, password):
            android("save", password)

        def delete_password(self, service, username):
            if not android("delete"):
                raise PasswordDeleteError()

    install_download_adapter()
    keyring.set_keyring(AndroidKeyring())
    webbrowser.open = browser
    click.edit = edit
    auto_update.is_self_install_supported = lambda: False
    auto_update.run_background_check = lambda: None
    # Keep the upstream OAuth implementation, routing its prompt separately
    # from stdin (which may already contain piped code or binary SSH data).
    original_echo = auth.typer.echo
    original_flow = auth._run_remote_flow

    def oauth(config):
        urls = []

        def echo(message="", **kwargs):
            if str(message).strip().startswith("https://accounts.google.com/"):
                urls.append(message.strip())
            else:
                original_echo(message, **kwargs)

        auth.typer.echo = echo
        def prompt_code(prompt):
            if not urls:
                raise click.ClickException("Missing Google authorization URL")
            try:
                code = android("oauth", urls[-1]).strip()
            except RuntimeError:
                code = ""
            if not code:
                raise click.ClickException("Google login cancelled or unavailable")
            return code

        auth.input = prompt_code
        try:
            return original_flow(config)
        except click.ClickException:
            raise
        except Exception as exc:
            # Do not expose the authorization code or token response.
            raise click.ClickException(
                f"Google login failed ({type(exc).__name__}). Check network and retry."
            ) from None
        finally:
            auth.typer.echo = original_echo
            del auth.input

    auth._run_remote_flow = oauth
    if os.getenv("COLAB_INTERACTIVE"):
        from colab_cli import repl
        class LinePrompt:
            def __init__(self, **kwargs):
                pass

            def prompt(self, prompt, **kwargs):
                return input(prompt)

        repl.PromptSession = LinePrompt
        execution.is_stdin_tty = lambda: True

    # Android ships no system ssh. Use the packaged binaries and make sure
    # ProxyCommand starts this adapter, including the same keyring backend.
    base = ssh._ssh_base_args
    native = Path(sys.executable).parent

    def public_key(identity):
        key = Path(identity).expanduser()
        if not key.is_file():
            raise click.ClickException("SSH identity file not found")
        proc = subprocess.run([str(native / "libssh-keygen.so"), "-y", "-f", str(key)],
                              capture_output=True, text=True)
        if proc.returncode or not proc.stdout.strip():
            raise click.ClickException("Could not derive SSH public key")
        return proc.stdout.strip()

    ssh._pubkey_from_identity = public_key

    def ssh_args(proxy, identity):
        proxy = proxy.replace("-m colab_cli.cli", "-P -m mobile", 1)
        args = base(proxy, identity)
        args[:1] = [str(native / "libssh.so"), "-F", "/dev/null"]
        if not identity:
            path = Path.home() / ".ssh/id_ed25519"
            path.parent.mkdir(exist_ok=True)
            if not path.exists():
                subprocess.run([str(native / "libssh-keygen.so"), "-q", "-t",
                                "ed25519", "-N", "", "-f", str(path)], check=True)
            args += ["-i", str(path)]
        return args
    ssh._ssh_base_args = ssh_args
    if sys.argv[1:] in (["_sdk"], ["_sdk_proxy"]):
        import mobile_sdk
        sys.exit(mobile_sdk.run(sys.argv[1] == "_sdk_proxy"))
    import mobile_drive
    import mobile_monitor
    cli.app.command()(mobile_monitor.snapshot)
    mobile_drive.register(cli.app, lambda action, value: android(action, value))
    sys.argv[0] = "colab"
    cli.main()


if __name__ == "__main__":
    main()
