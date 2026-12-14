import csv
import json
import re
import statistics as stats
import sys
from collections import defaultdict
from html import escape
from pathlib import Path
from metrics import metrics


def key(r):
    return tuple(r[k] for k in ("api","width","height","scene","mode","scale"))


def evidence(path, row, sensors):
    log = (path/"run.log").read_text(errors="replace")
    for marker in ["GPU","FRAMEBUFFER","PROFILE","STARTUP_MS","LOAD_MS","PIPELINE_MS","BEGIN","END"]:
        hits = re.findall("LAB_"+marker+r"=([^\r\n]+)", log)
        if hits:
            row[marker.lower()] = hits[-1]
    if row["status"] != "OK":
        errors = re.findall(r"(?:REJECTED=|Caused by: java\.|NTSTATUS |#  EXCEPTION_|IllegalStateException: )([^\r\n]+)", log)
        if errors:
            row["error"] = errors[0]
        return [], []
    if "LAB_LIMIT=unlimited" not in log:
        raise ValueError("Invalidated: AFK limit enabled")
    if "RX 5600 XT" not in row.get("gpu","") or "BUILD SUCCESSFUL" not in log:
        raise ValueError("Missing device or successful exit")
    if row["kind"]=="pack" and ("profile" not in row or "Using shaderpack: lab.zip" not in log):
        raise ValueError("Missing Iris receipt")
    a,b = int(row["begin"]),int(row["end"])
    samples = [s for s in sensors if a<=s["ms"]<=b]
    for k in sorted({k for s in samples for k in s} - {"ms"}):
        values=[s[k] for s in samples if isinstance(s.get(k),(float,int))]
        if values:
            row[k]=stats.mean(values)
    with (path/"frames.csv").open() as f:
        frames = list(csv.DictReader(f))
    ns = [int(x["frame_ns"]) for x in frames]
    elapsed = 0
    for dt,x in zip(ns,frames):
        elapsed += dt
        if elapsed != int(x["elapsed_ns"]):
            raise ValueError("Broken timeline")
    if elapsed < row["seconds"]*1e9:
        raise ValueError("Truncated run")
    row.update(metrics(ns))
    return [(int(x["elapsed_ns"])/1e9,int(x["frame_ns"])/1e6) for x in frames], samples


def fmt(x):
    return "N/A" if x is None else f"{x:.2f}" if isinstance(x,float) else escape(str(x))


def table(rows,fields):
    return ("<div class=scroll><table><tr>"+"".join(f"<th>{escape(f)}</th>" for f in fields)+"</tr>"+
            "".join("<tr>"+"".join(f"<td>{fmt(r.get(f))}</td>" for f in fields)+"</tr>" for r in rows)+"</table></div>")


def chart(label,points):
    if not points:
        return ""
    top=max(y for _,y in points) or 1
    end=max(x for x,_ in points) or 1
    xy=" ".join(f"{x*860/end:.2f},{110-y*105/top:.2f}" for x,y in points)
    return (f"<div>{escape(label)} · 0–{top:.2f} · {end:.2f} s</div>"
            f'<svg viewBox="0 0 860 112"><polyline points="{xy}" stroke="#007977" stroke-width="1.2" fill="none"/></svg>')


def split(folder,a,b):
    from PIL import Image
    if not all((folder/r["id"]/"scene.png").exists() for r in (a,b)):
        return ""
    target=f'{a["id"]}-{b["id"]}.png'
    with Image.open(folder/a["id"]/"scene.png") as left, Image.open(folder/b["id"]/"scene.png") as right:
        w,h=left.size
        if right.size!=(w,h):
            raise ValueError("Different capture sizes")
        box=(w//2,0,w,h)
        left.paste(right.crop(box),box)
        if not (folder/target).exists():
            left.save(folder/target)
    return f'<figure>{fmt(a["scene"])} · {fmt(a["name"])} | {fmt(b["name"])}<br><img loading="lazy" src="{target}"></figure>'


def report(folder):
    cfg=json.loads((folder/"config.json").read_text())
    sensors=[]
    if (folder/"sensors.jsonl").exists():
        for line in (folder/"sensors.jsonl").read_text().splitlines():
            try:
                sensors.append(json.loads(line))
            except ValueError:
                pass
    rows=[]
    details=[]
    groups=defaultdict(list)
    for file in sorted(folder.glob("*/job.json"),key=lambda p:p.stat().st_mtime):
        r=json.loads(file.read_text())
        rows.append(r)
        try:
            frames,samples=evidence(file.parent,r,sensors)
        except (OSError,ValueError,KeyError) as err:
            r.update(status="FAILED",error=str(err))
            continue
        if not frames:
            continue
        r["sensor_samples"]=len(samples)
        # Compare the first/last fifth without removing slow outliers.
        part=max(1,len(frames)//5)
        r["tail_fps"]=1000/stats.mean(y for x,y in frames[-part:])
        r["start_fps"]=1000/stats.mean(y for x,y in frames[:part])
        r["drift_pct"]=100*(r["tail_fps"]/r["start_fps"]-1)
        if abs(r["drift_pct"])>10:
            r["warning"]="FPS drift >10%. Inspect timeline and system load."
        if samples and "other_3d" in samples[0] and any((x.get("other_3d") or 0)>10 for x in samples):
            r["warning"]="Other processes exceeded 10% 3D load"
        if cfg.get("ram_bytes") and "available_mb" in r:
            r["used_ram_gib"]=int(cfg["ram_bytes"])/2**30-r["available_mb"]/1024
        groups[key(r)+(r["preset"],r["name"],r.get("sha256"))].append(r)
        label=f'{r["name"]} {r["preset"]} · {r["scene"]} {r["mode"]} {r["width"]}×{r["height"]} #{r["repeat"]}'
        # Keep each bucket's extrema, leave the raw timeline in CSV.
        stride=max(1,len(frames)//1000)
        visible=frames
        if stride>1:
            visible=[]
            for i in range(0,len(frames),stride):
                chunk=frames[i:i+stride]
                visible.extend(sorted({min(chunk,key=lambda p:p[1]),max(chunk,key=lambda p:p[1])}))
        charts=chart("Frame time (ms)",visible)+chart("FPS",[(x,1000/y) for x,y in visible])
        for k in ("gpu_3d","vram_bytes","cpu",*(k for k in r if "temperature" in k or "clock" in k)):
            charts+=chart(k,[((s["ms"]-int(r["begin"]))/1000,s[k]) for s in samples if s.get(k) is not None])
        uid=r["id"]
        img=f'<img loading="lazy" src="{uid}/scene.png">' if r["capture"] else ""
        details.append(f'<details><summary>{escape(label)}</summary><a href="{uid}/frames.csv">CSV</a>{charts}{img}<pre>{escape(json.dumps(r,indent=2))}</pre></details>')
    (folder/"errors.log").write_text("".join(
        f'{r["id"]} {r["name"]} {r["scene"]} #{r["repeat"]} {r.get("error",r.get("warning",""))}\n'
        for r in rows if r["status"]!="OK" or r.get("warning")),encoding="utf8")
    fields=list(dict.fromkeys(k for r in rows for k in r))
    summary=[]
    comparisons=[]
    gallery=[]
    for group,runs in groups.items():
        fps=[r["fps"] for r in runs]
        mean=stats.mean(fps)
        cv=100*stats.stdev(fps)/mean if len(fps)>1 else None
        r=runs[0]
        ref=[t["fps"] for t in rows if key(t)==key(r) and t["kind"]=="iris-off" and t["status"]=="OK"]
        item={**r,"avg":mean,"runs":len(fps),"CV %":cv,"vs Iris %":(mean/stats.mean(ref)-1)*100 if ref else None,
              "quality":"UNSTABLE" if cv and cv>5 else "INCOMPLETE" if len(fps)<cfg["repeats"] else "OK"}
        summary.append(item)
        if r["name"]=="NOISE DEV":
            old=[x for g,v in groups.items() if g[:-2]==group[:-2] and g[-2]=="NOISE 0.3.0" for x in v]
            pairs=[(x,y) for x in old for y in runs if x["repeat"]==y["repeat"]]
            if pairs:
                delta=(stats.mean(y["fps"] for x,y in pairs)/stats.mean(x["fps"] for x,y in pairs)-1)*100
                comparisons.append({**item,"pairs":len(pairs),"DEV Δ %":delta})
                gallery.append(split(folder,*pairs[0]))
    (folder/"results.json").write_text(json.dumps(dict(config=cfg,runs=rows,summary=summary,noise=comparisons),indent=2))
    with (folder/"results.csv").open("w",newline="",encoding="utf-8-sig") as f:
        writer=csv.DictWriter(f,fields)
        writer.writeheader()
        writer.writerows(rows)
    base="name preset width height scene mode api scale".split()
    content="""<!doctype html><meta charset=utf-8><title>TestLab · Hardware</title>
<style>body{font:16px system-ui;margin:4%;color:#18314a}table{border-collapse:collapse;font-size:14px}td,th{padding:9px;white-space:nowrap;border-bottom:1px solid #ccd}th{background:#e5f3f2}.scroll{overflow:auto}svg,img{width:100%;max-width:1100px;background:#f2f6f7}summary{cursor:pointer;padding:12px}pre{white-space:pre-wrap}</style>
<h1>Minecraft TestLab · Hardware 1.0</h1>"""
    content+=f'{fmt(cfg.get("cpu"))} · {fmt(cfg.get("gpu"))} · Minecraft 26.3 · Iris 1.12.3 / Sodium 0.9.4 where enabled'
    content+='<p>Render intervals, not display FPS. Frozen simulation · TPS N/A. GPU 3D and dedicated bytes are system totals. N/A = no sensor samples or missing reference. Temperature, power and clocks require LibreHardwareMonitor WMI. Pipeline time includes Iris setup and compilation when recorded. Driver cache is not cleared.</p>'
    content+=f'<details><summary>Configuration</summary><pre>{escape(json.dumps(cfg,indent=2))}</pre></details>'
    if (folder/"validation.txt").exists():
        content+="<pre>"+escape((folder/"validation.txt").read_text(encoding="utf8"))+"</pre>"
    if (folder/"presentmon.csv").exists():
        content+='<p><a href="presentmon.csv">PresentMon CSV</a></p>'
    accepted=[r for r in rows if r["status"]=="OK"]
    failures=[r for r in rows if r["status"]!="OK"]
    content+=f'<p><a href="results.csv">CSV</a> · <a href="results.json">JSON</a> · <a href="errors.log">Log</a> · {len(accepted)} accepted · {len(failures)} rejected</p>'
    content+="<h2>Runs</h2>"+table(accepted,base+"repeat fps low1 low01 frames mean_ms p99_ms median_fps gpu_3d vram_bytes cpu available_mb used_ram_gib drift_pct warning".split())
    if failures:
        content+="<details><summary>FAILED · rejected attempts</summary>"+table(failures,["id","name","scene","repeat","error"])+"</details>"
    content+="<h2>Repeatability</h2>"+table(summary,base+["runs","avg","CV %","vs Iris %","quality"])
    content+="<h2>NOISE 0.3.0 → DEV</h2>"+(table(comparisons,base+["pairs","DEV Δ %"]) if comparisons else "N/A")
    content+="".join(gallery)+"<h2>Timelines & originals</h2>"+"".join(details)
    (folder/"index.html").write_text(content,encoding="utf8")


if __name__=="__main__":
    report(Path(sys.argv[1]))

