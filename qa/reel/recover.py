"""Read the pinned 49385801693 receipts as data only, not a successful film run."""
from pathlib import Path
from zipfile import ZipFile
import csv, json, os, re, hashlib, subprocess
from PIL import Image

out=Path('recovered')
out.mkdir()
preview = os.environ['PRESET']=='BALANCED'
arm='preview' if preview else 'release'
sha='bdcfd145fe88722bc4ff58f7576faa108173161e3ddbe43d84abbfafd9a19dda' if preview else '0a3a7f7c867144ef62ef49e04b6b6d0c0fff2939a87f12a194b4ea795c4c7b20'
with open('prior.zip','rb') as f:
    assert hashlib.file_digest(f,'sha256').hexdigest()==sha
with ZipFile('prior.zip') as z:
    def get(s):
        name,=[x for x in z.namelist() if x.endswith('/'+s)]
        assert z.getinfo(name).file_size<25_000_000
        return z.read(name)
    (out/'inventory.txt').write_text('\n'.join(z.namelist()))
    logs=get('client.txt').decode(errors='replace')
    errors=[line[:530] for line in logs.splitlines() if re.search(r'TESTLAB_|Exception|AssertionError|Caused by:|Description:|at io.github.beykusy.testlab|Error:|Profile: ',line)]
    (out/'diagnostic.txt').write_text('\n'.join(errors[-110:]))
    manifest=json.loads(get('reel.json'))
    assert manifest['arm']==arm and manifest['preset']=='BALANCED'
    assert get('source-commit.txt').decode().strip()=='57febcf8037d1ec7f254adbaef431a2814170d8d'
    for scene in ['sunset','cave']:
        if not any(x.endswith('/'+scene+'/timeline.tsv') for x in z.namelist()): continue
        d=out/scene
        d.mkdir()
        tsv=get(scene+'/timeline.tsv')
        (d/'timeline.tsv').write_bytes(tsv)
        rows=list(csv.DictReader(tsv.decode().splitlines(),delimiter='\t'))
        markers=[]
        for i,row in enumerate(rows):
            assert int(row['frame'])==i and int(row['readback_renders'])>0 and int(row['iris_end'])>int(row['iris_start'])>=48
            assert row['weather']=='clear' and int(row['distance'])==20 and float(row['fov'])==70.0
            name=f'frame-{i:04d}.png'
            buf=get(f'{scene}/frames/{name}')
            f=Path(name);f.write_bytes(buf)
            with Image.open(f) as im:
                assert im.format=='PNG' and im.size==(1080,1920)
                im.verify()
            markers.append(hashlib.sha256(buf).hexdigest())
            if i==84: (d/'reference-84.png').write_bytes(buf)
        if not rows: continue
        assert len(set(markers))==len(rows)
        v=d/(scene+'.mp4')
        subprocess.run(['ffmpeg','-loglevel','error','-y','-framerate','24','-i','frame-%04d.png','-frames:v',str(len(rows)),'-an','-c:v','libx264','-threads','3','-preset','fast','-crf','15','-pix_fmt','yuv420p','-movflags','+faststart',str(v)],check=True)
        meta=dict(pack=manifest,run=49385801693,source_sha256=sha,frame_sha256=markers,mp4_sha256=hashlib.sha256(v.read_bytes()).hexdigest(),frames=len(rows),full_rail=len(rows)==168,run_passed=False)
        (d/'recording.json').write_text(json.dumps(meta,indent=2))
