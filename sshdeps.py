import gzip, subprocess, hashlib, pathlib, concurrent.futures
packages={}
for block in gzip.open('tools/packages.gz','rt').read().split('\n\n'):
 d=dict(line.split(': ',1) for line in block.splitlines() if ': ' in line)
 if 'Package' in d: packages[d['Package']]=d
def fetch(name):
 d=packages[name]
 f=pathlib.Path('tools/'+name+'.deb')
 if not f.exists():subprocess.run(['curl','-fsSL','--retry','2','https://packages.termux.dev/apt/termux-main/'+d['Filename'],'-o',f],check=True)
 assert hashlib.sha256(f.read_bytes()).hexdigest()==d['SHA256']
 subprocess.run(['dpkg-deb','-x',f,'tools/termux'],check=True)
with concurrent.futures.ThreadPoolExecutor(6) as pool:list(pool.map(fetch,'openssh ldns krb5 libandroid-support openssl libedit zlib libandroid-glob libandroid-shmem libresolv-wrapper'.split()))
