from pathlib import Path
import zipfile,hashlib,shutil
aar=Path('build/aar')
jni=aar/'jni/arm64-v8a'
assets=aar/'assets'
assets.mkdir(exist_ok=True)
termux=Path('tools/termux/data/data/com.termux/files/usr')
for name in ['ssh','ssh-keygen']:
 shutil.copy(termux/'bin'/name,jni/f'lib{name}.so')
shutil.copy('tools/site/opt/lib/libc++_shared.so',jni)
dest=assets/'colab.zip'
with zipfile.ZipFile(dest,'w',zipfile.ZIP_DEFLATED,compresslevel=2) as z:
 def tree(src,target):
  for f in sorted(Path(src).rglob('*')):
   rel=f.relative_to(src)
   if f.is_file() and not set(rel.parts)&{'__pycache__','test','tests','idlelib','tkinter','ensurepip','turtledemo','opt'} and f.suffix not in ['.pyc','.a']:
    z.write(f,target+'/'+str(rel))
 tree('tools/py/prefix/lib/python3.13','lib/python3.13')
 tree('tools/site','packages')
 tree('tools/kernel/jupyter_kernel_client','packages/jupyter_kernel_client')
 tree('upstream/src/colab_cli','packages/colab_cli')
 for f in ['README.md','skills/colab-operator/SKILL.md','LICENSE']:
  z.write('upstream/'+f,'packages/colab_cli/'+Path(f).name)
 z.write('tools/kernel/LICENSE','packages/jupyter_kernel_client/LICENSE')
 z.writestr('packages/google_colab_cli-0.7.1+8ba63ff.dist-info/METADATA','Metadata-Version: 2.1\nName: google-colab-cli\nVersion: 0.7.1+8ba63ff\n')
 for name in 'android-support crypto.so.4 ldns gssapi_krb5.so.2 z.so.1 ssl.so.4 krb5.so.3 k5crypto.so.3 com_err.so.3 krb5support.so.0 android-glob resolv_wrapper'.split():
  n='lib'+name+('' if '.so' in name else '.so')
  z.write(termux/'lib'/n,'ssh/'+n)
 tree(termux/'share/doc','licenses/termux')
 z.write('lib/mobile.py','packages/mobile.py')
(assets/'colab.sha256').write_text(hashlib.sha256(dest.read_bytes()).hexdigest())
