#!/usr/bin/env python3
"""Verify complete, matched evidence and write a pixel-exact comparison gallery."""
import argparse
import csv
import hashlib
import html
import json
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageStat

SCENES = ("plains", "forest", "shore", "night", "storm")
FIELDS = ("scene", "x", "y", "z", "yaw", "pitch", "time", "weather", "fov", "distance",
          "warmframes", "renderer", "sentinel", "observed_frames", "variant")
SIZE = (640, 360)


def frame(path):
    raw = path.read_bytes()
    with Image.open(path) as im:
        if im.format != "PNG" or im.size != SIZE:
            raise ValueError(f"{path.name}: original must be PNG at {SIZE}")
        im = im.convert("RGB")
    if max(ImageStat.Stat(im).stddev) < 3 or len(im.getcolors(128) or range(129)) < 32:
        raise ValueError(f"{path.name}: flat/blank/not game-like")
    return im, raw


def verified_rows(directory, variant, expected):
    with (directory / "capture.tsv").open(encoding="utf-8", newline="") as source:
        reader = csv.DictReader(source, delimiter="\t")
        if tuple(reader.fieldnames) != FIELDS:
            raise ValueError("Unexpected capture metadata")
        rows = list(reader)
    if [r["scene"] for r in rows] != expected:
        raise ValueError(f"{variant}: missing, reordered or duplicate scenes")
    if any(r["variant"] != variant or "llvmpipe" not in r["renderer"].lower()
           or not 12 <= int(r["warmframes"]) <= int(r["observed_frames"])
           or int(r["warmframes"]) > 180 or not r["sentinel"] for r in rows):
        raise ValueError(f"{variant}: runtime attestation failed")
    return rows


def compose(left, right, path):
    w, h = left.size
    seam = w // 2
    merged = Image.new("RGB", (w, h))
    merged.paste(left.crop((0, 0, seam, h)), (0, 0))
    merged.paste(right.crop((seam, 0, w, h)), (seam, 0))
    # Exactly one column is the seam; nothing is rescaled or reprojected.
    draw = ImageDraw.Draw(merged)
    draw.line((seam, 0, seam, h - 1), fill=(255, 255, 255))
    for label, x in [("Vanilla renderer (Fabric fixture)", 10), ("NOISE Shaders 0.3.0 (Iris)", seam + 10)]:
        bbox = draw.textbbox((x, 13), label)
        draw.rectangle((bbox[0]-4, bbox[1]-3, bbox[2]+4, bbox[3]+3), fill=(20, 20, 20))
        draw.text((x, 13), label, fill=(255, 255, 255))
    merged.save(path)


def compare(baseline, noise, output, selection):
    expected = list(SCENES) if selection == "all" else [selection]
    a, b = verified_rows(baseline, "baseline", expected), verified_rows(noise, "noise", expected)
    output.mkdir(parents=True, exist_ok=True)
    report = []
    sections = []
    for left_meta, right_meta in zip(a, b, strict=True):
        if any(left_meta[field] != right_meta[field] for field in FIELDS[:-2]):
            raise ValueError(f"Unmatched scene conditions: {left_meta['scene']}")
        scene = left_meta["scene"]
        left, left_raw = frame(baseline / f"{scene}.png")
        right, right_raw = frame(noise / f"{scene}.png")
        diff = ImageChops.difference(left, right)
        if diff.getbbox() is None or sum(ImageStat.Stat(diff).mean) / 3 < 0.5:
            raise ValueError(f"{scene}: no meaningful renderer difference")
        (output / f"{scene}-vanilla.png").write_bytes(left_raw)
        (output / f"{scene}-noise.png").write_bytes(right_raw)
        diff.save(output / f"{scene}-difference.png")
        compose(left, right, output / f"{scene}-split.png")
        report.append({
            **{field: left_meta[field] for field in FIELDS[:-2]},
            "vanilla_rendered_frames": int(left_meta["observed_frames"]),
            "noise_rendered_frames": int(right_meta["observed_frames"]),
            "vanilla_sha256": hashlib.sha256(left_raw).hexdigest(),
            "noise_sha256": hashlib.sha256(right_raw).hexdigest(),
            "mean_absolute_rgb_difference": round(sum(ImageStat.Stat(diff).mean) / 3, 3),
        })
        sections.append(f"<section><h2>{html.escape(scene)}</h2>"
                        f'<img src="{scene}-split.png" width="640" height="360" alt="Matched split-screen">'
                        f'<p><a href="{scene}-vanilla.png">Vanilla renderer original</a> · '
                        f'<a href="{scene}-noise.png">NOISE original</a> · '
                        f'<a href="{scene}-difference.png">Pixel differences</a></p></section>')
    (output / "evidence.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    (output / "index.html").write_text(
        '<!doctype html><meta charset="utf-8"><title>Minecraft TestLab</title>'
        '<main><h1>Vanilla renderer vs NOISE Shaders 0.3.0</h1>'
        '<p>Both sides are real 26.3 game frames. The left profile has Fabric only for the fixture; '
        'it has no Iris, Sodium, or shaderpack. Both rendered on CPU. '
        'Each half uses the corresponding pixels from the same declared camera, not scaled images.</p>'
        + "".join(sections) + "</main>", encoding="utf-8")
    print(f"TESTLAB_MATCHED_COMPARISONS={len(report)}")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--baseline", type=Path, required=True)
    cli.add_argument("--noise", type=Path, required=True)
    cli.add_argument("--output", type=Path, required=True)
    cli.add_argument("--scenes", choices=("all", *SCENES), default="all")
    args = cli.parse_args()
    compare(args.baseline, args.noise, args.output, args.scenes)
