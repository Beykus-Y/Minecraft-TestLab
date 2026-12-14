from pathlib import Path
import hashlib,json,os,subprocess
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

name = 'NOISE-Shaders_v0.3.0.zip'
original = '6c4f469d365fc668f8c5cc9254aa932d0633b51a64bde6d554967620cf1d0138'
source = Path('build/profile-input/noise/shaderpacks')
manifest = dict(name=name, sha256=original, preset='BALANCED', arm=os.environ['ARM'])

def git(repo, *args):
    return subprocess.check_output(['git', '-C', repo, *args], text=True).strip()

if os.environ['ARM'] == 'preview':
    base, overlay = Path('.qa/dev'), Path('.qa/cave')
    target = 'shaders/lib/noise_volumetrics.glsl'
    assert git(base, 'rev-parse', 'HEAD') == 'b53b7e5f561e2cec81fbad1f16a198d372cfad99'
    assert git(overlay, 'rev-parse', 'HEAD') == '53d6f32fa351dfe3681b1f83415a0287f9f67d6c'
    assert git(base, 'rev-parse', 'HEAD:'+target) == '84a05f807e26e73aac1c10b99c6ec2351de95e59'
    assert git(overlay, 'rev-parse', 'HEAD:'+target) == '0c6c7ac75da291a155993a12e8c23460ef27e969'
    assert not git(base, 'status', '--porcelain') and not git(overlay, 'status', '--porcelain')
    new = 'NOISE-040-b53b7e5f-plus-cave-53d6f32f.zip'
    with ZipFile(source / new, 'w') as archive:
        for path in git(base, 'ls-tree', '-r', '--name-only', 'HEAD', '--', 'shaders').splitlines():
            file = (overlay if path == target else base) / path
            assert not file.is_symlink() and file.is_file()
            archive.writestr(ZipInfo(path), file.read_bytes(), compress_type=ZIP_DEFLATED)
    sha = hashlib.sha256((source/new).read_bytes()).hexdigest()
    for path in [Path('build.gradle'),Path('src/main/java/io/github/beykusy/testlab/ShowcaseCapture.java'),
                 source.parent / 'config/iris.properties']:
        raw = path.read_text()
        assert name in raw
        path.write_text(raw.replace(name, new).replace(original, sha))
    (source/name).unlink()
    (source/(name+'.txt')).rename(source/(new+'.txt'))
    manifest.update(name=new, sha256=sha, base=git(base,'rev-parse','HEAD'),
                    overlay=git(overlay,'rev-parse','HEAD'), path=target)
Path("build/showcase-diagnostics/reel.json").write_text(json.dumps(manifest, indent=2))

fixture = Path('src/main/java/io/github/beykusy/testlab/ShowcaseCapture.java')
src = fixture.read_text()
assert 'Lens.at(ShowcaseLayout.build(level,id),0)' in src
fixture.write_text(src.replace('Lens.at(ShowcaseLayout.build(level,id),0)','Lens.at(Wild.build(level,id),0)')
    .replace('int probes=shot.storm()', 'Lens.scout(test,shot,variant,root); int probes=shot.storm()')
    .replace('DISTANCE=12','DISTANCE=20').replace('MEDIUM','BALANCED')
    .replace(',900);',',4000);').replace(', 900);',', 4000);').replace('false,420','false,1800')
    .replace('loadedCameraFootprint(client,shot),420','loadedCameraFootprint(client,shot),1800'))
assert 'RENDER_SCALE=1.00' in (source/(manifest['name']+'.txt')).read_text().splitlines()
assert 'UPSCALE_MODE=0' in (source/(manifest['name']+'.txt')).read_text().splitlines()
gradle=Path('build.gradle')
gradle.write_text(gradle.read_text().replace('-Xmx3G','-Xmx6G'))
