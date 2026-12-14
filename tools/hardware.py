import contextlib
import hashlib
import itertools
import json
import re
import shutil
import subprocess as sp
import sys
import time
import uuid
import zipfile
from pathlib import Path
from prepare_profile import PINS, PACK, fetch


BUILD = Path("build")
PINS_DIR = BUILD / "pins"
DEV = "7b4bfe3cd97d7d1d78aacacd7be7e905cca094af"
SCENES = "forest shore night storm sunset cave vista village".split()


def profiles(path):
    with zipfile.ZipFile(path) as z:
        if z.testzip():
            raise ValueError("ZIP CRC")
        names = [s for s in z.namelist() if s.endswith("shaders/shaders.properties")]
        if not names:
            if not any("shaders/" in n for n in z.namelist()):
                raise ValueError("No shaders directory")
            return {}
        data = z.read(names[0]).decode("utf8", "replace")
    return dict(re.findall(r"^profile\.([\w.-]+)\s*=\s*(.*)$", re.sub(r"\\\r?\n", " ", data), re.M))


def settings(table, preset, parents=()):
    if preset == "default":
        return {}
    if preset in parents or preset not in table:
        raise ValueError(f"Unknown or recursive profile {preset}")
    result = {}
    for entry in table[preset].split():
        if entry.startswith("profile."):
            result.update(settings(table, entry[8:], parents+(preset,)))
        elif re.fullmatch(r"!?\w+", entry):
            result[entry.lstrip("!")] = str(not entry.startswith("!")).lower()
        else:
            k, v = re.split("[:=]", entry, maxsplit=1)
            result[k] = v
    return result


def pack_path(name):
    if name == "release":
        path = PINS_DIR / PACK
        fetch(path, PINS[PACK])
        return path
    if name == "dev":
        repo = BUILD / "noise"
        if not repo.exists():
            sp.run(["git", "clone", "https://github.com/Beykus-Y/NOISE-Shaders.git", repo], check=True)
        path = PINS_DIR / "dev.zip"
        sp.run(["git", "-C", repo, "archive", "--format=zip", "-o", "../pins/dev.zip", DEV, "shaders"], check=True)
        return path
    return Path(name)


def stage(job, spec):
    if not re.fullmatch("[a-f0-9]{12}",job["id"]):
        raise ValueError("Invalid run ID")
    if job["kind"] not in ("vanilla","sodium","iris-off","pack"):
        raise ValueError("Invalid renderer")
    if job["api"] not in ("opengl","vulkan") or not re.fullmatch(r"[\w.-]+",job["preset"]):
        raise ValueError("Invalid graphics backend or preset")
    for field in ("width","height","distance","sim","fov","seconds","heap","warm"):
        if type(job[field]) is not int or job[field] < (0 if field=="warm" else 1):
            raise ValueError(field)
    if job["seconds"]>3600 or type(job["capture"]) is not bool:
        raise ValueError("Invalid duration or capture flag")
    root = BUILD / "stage" / job["id"]
    root.mkdir(parents=True)
    (root/"options.txt").write_text(f"preferredGraphicsBackend:{job['api']}\nenableVsync:false\nmaxFps:260\nfullscreen:false\nparticles:2\nsoundCategory_master:0.0\n")
    kind = job["kind"]
    if kind != "vanilla":
        fetch(PINS_DIR/"sodium.jar", PINS["sodium.jar"])
    if kind in ("iris-off", "pack"):
        fetch(PINS_DIR/"iris.jar", PINS["iris.jar"])
        (root/"config").mkdir()
        (root/"config/iris.properties").write_text("enableShaders=" + ("true\nshaderPack=lab.zip\n" if kind=="pack" else "false\n"))
    if kind == "pack":
        path = pack_path(spec["zip"])
        options = settings(profiles(path), job["preset"])
        options.update(spec.get("options", {}))
        job["requested_options"]=options
        if spec.get("options") and job["preset"]!="default":
            raise ValueError("Use preset default for custom option overrides")
        if job["scale"]!="native" and not spec.get("options"):
            raise ValueError("Scaling requires explicit pack options")
        job["sha256"] = hashlib.sha256(path.read_bytes()).hexdigest()
        (root/"shaderpacks").mkdir()
        shutil.copyfile(path, root/"shaderpacks/lab.zip")
        (root/"shaderpacks/lab.zip.txt").write_text("".join(f"{k}={v}\n" for k,v in sorted(options.items())))
    (BUILD/"job.properties").write_text("".join(f"{k}={v}\n" for k,v in job.items()
        if k in "id kind preset width height mode api scene heap sim distance fov warm seconds capture".split()), encoding="ascii")


def queue(cfg):
    for i in range(cfg["repeats"]):
        specs = cfg["configs"]
        for spec in (specs if i%2==0 else specs[::-1]):
            for (w,h),scene,mode in itertools.product(cfg["sizes"],cfg["scenes"],cfg["modes"]):
                if scene not in SCENES or mode not in ("static","cinematic","gameplay"):
                    raise ValueError("Invalid scene/mode")
                job = {k:cfg[k] for k in "api heap distance sim fov warm seconds capture".split()}
                job.update(id=uuid.uuid4().hex[:12],kind=spec.get("kind","pack"),
                           width=w,height=h,scene=scene,mode=mode,repeat=i+1,name=spec["name"],
                           preset=spec.get("preset","default"),scale=spec.get("scale","native"))
                yield job,spec


@contextlib.contextmanager
def monitor(out):
    file=out/"sensors.jsonl"
    process=sp.Popen(["powershell.exe","-NoProfile","-File","tools/sensors.ps1",str(file)],
                     creationflags=sp.CREATE_NO_WINDOW)
    try:
        yield
    finally:
        Path(str(file)+".stop").touch()
        try:
            process.wait(10)
        except sp.TimeoutExpired:
            process.terminate()


def main(profile, config, gradle, plan):
    import os
    cfg=json.loads(Path(config if profile=="Custom" else "benchmark.json").read_text())
    if profile=="Standard":
        cfg.update(warm=30,seconds=60,repeats=3,sizes=[[1920,1080],[2560,1440]],scenes=SCENES,modes=["static","cinematic"])
    if cfg["repeats"]<1 or not cfg["configs"]:
        raise ValueError("Empty queue")
    jobs=list(queue(cfg))
    if not jobs or len({(j["name"],j["preset"],j["scale"],j["scene"],j["mode"],j["width"],j["height"],j["repeat"]) for j,_ in jobs}) != len(jobs):
        raise ValueError("Empty or duplicate runs")
    print(len(jobs),"runs, estimated minutes incl. startup:",round(len(jobs)*(cfg["warm"]+cfg["seconds"]+50)/60,1),flush=True)
    if plan=="True":
        return
    out=BUILD/time.strftime("results-%Y%m%d-%H%M%S")
    out.mkdir(parents=True)
    cfg.update(ram_bytes=os.getenv("LAB_RAM"),cpu=os.getenv("LAB_CPU"),gpu=os.getenv("LAB_GPU"),commit=sp.check_output(["git","rev-parse","HEAD"],text=True).strip())
    (out/"config.json").write_text(json.dumps(cfg,indent=2))
    with monitor(out):
        execute(out, jobs, gradle)
        for _ in range(cfg.get("retries",1)):
            pending=retry_jobs(out,cfg)
            if not pending:
                break
            execute(out,pending,gradle)
    sp.run([sys.executable,"tools/report.py",out],check=True)
    if retry_jobs(out,cfg) or not any(r["status"]=="OK" for r in json.loads((out/"results.json").read_text())["runs"]):
        raise SystemExit(1)


def retry_jobs(out,cfg):
    previous=[json.loads(p.read_text()) for p in out.glob("*/job.json")]
    def signature(r):
        return tuple(r[k] for k in ("name","kind","preset","api","width","height","scene","mode","repeat","scale"))
    passed={signature(r) for r in previous if r["status"]=="OK" and "LAB_LIMIT=unlimited" in (out/r["id"]/"run.log").read_text(errors="replace")}
    return [(job,spec) for job,spec in queue(cfg) if signature(job) not in passed]


def execute(out, jobs, gradle):
    for job,spec in jobs:
        path=out/job["id"]
        path.mkdir()
        print(path,job["name"],job["scene"],flush=True)
        try:
            stage(job,spec)
            start=time.monotonic()
            (path/"run.log").touch()
            with (path/"run.log").open("w") as log:
                result=sp.run([gradle,"hardware","--console=plain"],stdout=log,stderr=sp.STDOUT)
            job["wall_s"]=time.monotonic()-start
            src=BUILD/"hardware"/job["id"]
            if result.returncode:
                raise RuntimeError("Gradle/client failed")
            shutil.copyfile(src/"frames.csv",path/"frames.csv")
            if job["capture"]:
                shutil.copyfile(src/"scene.png",path/"scene.png")
            job["status"]="OK"
        except Exception as e:
            (path/"run.log").touch()
            job.update(status="FAILED",error=str(e))
        (path/"job.json").write_text(json.dumps(job,indent=2))
        if Path("tools/report.py").exists():
            sp.run([sys.executable,"tools/report.py",out])


if __name__=="__main__":
    main(*sys.argv[1:])

