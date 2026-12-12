"""Collect dependency licenses after Cargo/Gradle resolution; never reads private app data."""
import json,pathlib,subprocess,shutil,zipfile,io,xml.etree.ElementTree as ET
ROOT=pathlib.Path(__file__).resolve().parent.parent
def write(path,text):
    path.parent.mkdir(parents=True,exist_ok=True);path.write_text(text,encoding='utf-8')
def legal(name):
    n=pathlib.Path(name).name.lower()
    return n.startswith(('license','licence','copying','copyright','notice')) or n.endswith(('.license','.notice'))
meta=json.loads(subprocess.check_output(['cargo','metadata','--locked','--format-version','1'],cwd=ROOT))
index=['# Rust dependencies','','Each link supplies the exact upstream source for the distributed version.','']
for p in sorted(meta['packages'],key=lambda p:p['name']):
    if p['source'] is None:continue
    name=f"{p['name']}-{p['version']}";src=pathlib.Path(p['manifest_path']).parent;dest=ROOT/'licenses/rust'/name
    for f in src.iterdir():
        if f.is_file() and legal(f.name):dest.mkdir(parents=True,exist_ok=True);shutil.copyfile(f,dest/f.name)
        if f.is_dir() and f.name.lower() in ('license','licenses'):
            for sub in f.rglob('*'):
                if sub.is_file() and sub.stat().st_size<500000:
                    out=dest/sub.relative_to(src);out.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(sub,out)
    index.append(f"- **{name}** — {p.get('license') or 'see upstream license'}; [source](https://crates.io/api/v1/crates/{p['name']}/{p['version']}/download).")
write(ROOT/'licenses/rust/INDEX.md','\n\n'.join(index)+'\n')
android=['# Android runtime dependencies','','Exact Maven coordinates and license notices for the native APK.','']
cache=pathlib.Path.home()/'.gradle/caches/modules-2/files-2.1'
rows=(ROOT/'dist/android-artifacts.tsv').read_text(encoding='utf-8').splitlines()
ns={'m':'http://maven.apache.org/POM/4.0.0'}
def extract(z,dest,prefix=''):
    for n in z.namelist():
        if not n.endswith('/') and legal(n) and z.getinfo(n).file_size<500000:
            write(dest/(prefix+pathlib.Path(n).name),z.read(n).decode('utf-8',errors='replace'))
        if n in ('classes.jar',):
            with zipfile.ZipFile(io.BytesIO(z.read(n))) as inner:extract(inner,dest,'classes-')
for row in sorted(set(rows)):
    group,artifact,version,file=row.split('\t');coordinate=f'{group}:{artifact}:{version}';dest=ROOT/'licenses/android'/f'{group}.{artifact}-{version}'
    poms=list((cache/group/artifact/version).rglob('*.pom'));licenses=[]
    for pom in poms:
        tree=ET.parse(pom)
        for lic in tree.findall('.//m:licenses/m:license',ns):
            title=lic.findtext('m:name','see upstream',ns);url=lic.findtext('m:url','',ns);licenses.append(f'{title} ({url})')
    description='; '.join(sorted(set(licenses))) or 'See included archive notices and upstream Maven source.'
    repo='https://dl.google.com/dl/android/maven2/' if group.startswith('androidx.') or group.startswith('com.android.') else 'https://repo.maven.apache.org/maven2/'
    url=repo+group.replace('.','/')+f'/{artifact}/{version}/{artifact}-{version}-sources.jar'
    android.append(f'- **{coordinate}** — {description}; [source archive]({url}).')
    write(dest/'component.txt',coordinate+'\n'+description+'\nSource: '+url+'\n')
    with zipfile.ZipFile(file) as z:extract(z,dest)
write(ROOT/'licenses/android/INDEX.md','\n\n'.join(android)+'\n')
shutil.copyfile(ROOT/'LICENSE',ROOT/'licenses/android/Apache-2.0.txt')
web=ROOT/'licenses/web';web.mkdir(parents=True,exist_ok=True)
for package in ['hls.js','esbuild','typescript']:
    for f in (ROOT/'web/node_modules'/package).iterdir():
        if f.is_file() and legal(f.name):shutil.copyfile(f,web/(package+'-'+f.name))
assets=ROOT/'android/app/src/main/assets/notices'
shutil.copytree(ROOT/'licenses/android',assets,dirs_exist_ok=True)
shutil.copyfile(ROOT/'NOTICE',assets/'Crate-NOTICE.txt')
print(f'Collected {len(meta["packages"])-1} Cargo packages and {len(rows)} Android artifacts; no private app data read.')
