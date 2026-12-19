from typer.testing import CliRunner
from colab_cli.cli import app
from colab_cli import runtime, auth, auto_update
auto_update.run_background_check = lambda: None
import jupyter_kernel_client, zmq, ssl, requests
import json
from importlib.resources import files
from urllib.parse import urlparse,parse_qs
runner = CliRunner()
for command in app.registered_commands:
    name=command.name or command.callback.__name__.replace('_','-')
    result=runner.invoke(app,[name,'--help'],catch_exceptions=False)
    assert result.exit_code==0,(name,result.exception)
    print(name,end=' ',flush=True)
print('\nCommands:',len(app.registered_commands))
cfg=json.loads(files('colab_cli').joinpath('oauth_config.json').read_text())
flow=auth.InstalledAppFlow.from_client_config(cfg,auth.PUBLIC_SCOPES)
flow.redirect_uri=auth.REMOTE_REDIRECT_URI
url,_=flow.authorization_url(prompt='consent',token_usage='remote')
assert urlparse(url).hostname=='accounts.google.com'
params=parse_qs(urlparse(url).query)
assert params['code_challenge_method']==['S256']
assert params['redirect_uri']==[auth.REMOTE_REDIRECT_URI]
print('PKCE OK, ZeroMQ',zmq.zmq_version(),ssl.OPENSSL_VERSION)
