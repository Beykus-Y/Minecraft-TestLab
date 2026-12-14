"""Independent check using integer sums and heap selection, without metrics.py."""
import csv
import heapq
import json
import math
from pathlib import Path
import sys


def verify(folder):
    rows=json.loads((folder/"results.json").read_text())["runs"]
    accepted=0
    for r in rows:
        if r["status"]!="OK":
            if "fps" in r:
                raise ValueError("Failed job with FPS")
            continue
        with (folder/r["id"]/"frames.csv").open() as f:
            frames=[int(t["frame_ns"]) for t in csv.DictReader(f)]
        for field,divisor in (("fps",1),("low1",100),("low01",1000)):
            n=(len(frames)+divisor-1)//divisor
            selected=heapq.nlargest(n,frames)
            expected=1e9*n/sum(selected)
            if not math.isclose(expected,r[field],rel_tol=1e-10):
                raise ValueError((r["id"],field,expected,r[field]))
        for p in (50,95,99,99.9):
            count=math.ceil(len(frames)*p/100)
            if heapq.nsmallest(count,frames)[-1]/1e6!=r[f"p{p}_ms"]:
                raise ValueError((r["id"],p))
        accepted+=1
    print(f"Verified {accepted} runs, {len(rows)-accepted} failed attempts excluded")
    if not accepted:
        raise ValueError("No measurements")


if __name__=="__main__":
    verify(Path(sys.argv[1]))
