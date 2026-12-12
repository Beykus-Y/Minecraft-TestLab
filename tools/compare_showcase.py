#!/usr/bin/env python3
"""Check repeatable hosted captures and build a native-size gallery for human review."""
from __future__ import annotations

import argparse
import csv
from dataclasses import dataclass
import hashlib
import html
import io
import json
import math
from pathlib import Path
import re
import sys

from PIL import Image, ImageChops, ImageDraw, ImageStat

FIELDS = (
    "scene", "repeat", "x", "y", "z", "yaw", "pitch", "time", "weather",
    "fov", "distance", "width", "height", "warmframes", "renderer", "world_seed",
    "sentinel", "observed_frames", "variant",
)
VARIANTS = ("baseline", "noise")
SIZES = ((1280, 720), (960, 540), (854, 480))
PRIMARY_SIZE = SIZES[0]
MIN_SCENES = 6
MIN_WARM_FRAMES = 48
PACK = "NOISE-Shaders_v0.3.0.zip"
PACK_SHA = "6c4f469d365fc668f8c5cc9254aa932d0633b51a64bde6d554967620cf1d0138"
PRESETS = ("POTATO", "LOW", "MEDIUM", "BALANCED", "HIGH", "ULTRA")
SLUG = re.compile(r"[a-z0-9][a-z0-9_-]{0,40}")
SHA = re.compile(r"[0-9a-f]{40}")
EVIDENCE_LINK = re.compile(
    r"https://github\.com/Beykus-Y/Minecraft-TestLab/actions/runs/\d+(?:/job/\d+)?"
)
PAIR_FIELDS = tuple(field for field in FIELDS if field not in ("repeat", "variant", "observed_frames"))
RUBRIC = (
    "Check the full-size originals, not just the thumbnail. Camera aim, horizon and "
    "foreground anchors must align; label what's being compared without implying this is a stock "
    "Vanilla launcher. Reject views dominated by empty sky, weak geometry or unreadable darkness.",
    "Place the treatment's subject on both sides of the divider. For water or reflections, "
    "check visible water on the NOISE side; for lamps and fog, compare like-for-like surfaces "
    "rather than different block colors or lighting on opposite sides.",
    "Look at the feature-local difference and the two same-variant originals. Reject effects "
    "that disappear after a repeat or changes explained mainly by particles, lens exposure, "
    "global grading or scene drift. The difference maps do not rate beauty or shader correctness.",
    "Record accept/reject and a concrete visual observation per scene. A showcase needs at least "
    "six independently accepted scenes, even if the script generated more comparison candidates.",
)


class InvalidEvidence(ValueError):
    """The available receipts or pixels do not qualify for the visual showcase."""


@dataclass(frozen=True)
class Frame:
    original: bytes
    rgb: Image.Image
    sha256: str


@dataclass(frozen=True)
class Receipt:
    metadata: dict
    rows: dict
    sidecar_bytes: bytes
    tsv_bytes: bytes


def expect(condition, message):
    if not condition:
        raise InvalidEvidence(message)


def validate_scene_ids(selection, canary):
    expect(all(SLUG.fullmatch(scene) for scene in selection)
           and len(selection) == len(set(selection)), "scene list contains a duplicate or invalid ID")
    expect((1 <= len(selection) <= 16) if canary else (MIN_SCENES <= len(selection) <= 16),
           "strict showcase needs at least six requested scenes; use --canary for early previews")


def parse_json(raw):
    def pairs(items):
        result = dict(items)
        expect(len(result) == len(items), "duplicate JSON metadata key")
        return result

    def reject_constant(value):
        raise InvalidEvidence(f"invalid JSON number: {value}")

    return json.loads(raw, object_pairs_hook=pairs, parse_constant=reject_constant)


def verify_metadata(metadata, variant, source_commit, preset, selection):
    expect(isinstance(metadata, dict) and type(metadata.get("schema")) is int
           and metadata["schema"] == 1, "unsupported showcase metadata schema")
    expect(metadata.get("source_commit") == source_commit
           and metadata.get("minecraft") == "26.3" and metadata.get("variant") == variant,
           f"{variant}: source commit, game or variant differs from the requested evidence")
    size = metadata.get("width"), metadata.get("height")
    expect(all(type(v) is int for v in size) and size in SIZES,
           f"{variant}: unapproved dimensions {size}; 640x360 is debug only")
    fallback = metadata.get("fallback_reason")
    if size == PRIMARY_SIZE:
        expect(fallback is None, f"{variant}: primary resolution does not have a fallback reason")
    else:
        expect(isinstance(fallback, dict) and fallback.get("kind") in
               ("timeout", "oom", "renderer_limit")
               and isinstance(fallback.get("measured"), str)
               and 16 <= len(fallback["measured"].strip()) <= 500
               and isinstance(fallback.get("evidence"), str)
               and EVIDENCE_LINK.fullmatch(fallback["evidence"]),
               f"{variant}: reduced size requires a logged measurement and exact hosted-run evidence")
    graphics = metadata.get("graphics")
    expect(isinstance(graphics, dict) and type(graphics.get("simulation_distance")) is int
           and 2 <= graphics["simulation_distance"] <= 32
           and type(graphics.get("frame_delta")) in (int, float) and graphics["frame_delta"] == 1,
           f"{variant}: missing common reproducible graphics settings")
    descriptions = metadata.get("scene_descriptions")
    expect(isinstance(descriptions, dict)
           and all(isinstance(descriptions.get(scene), str)
                   and 25 <= len(descriptions[scene].strip()) <= 700 for scene in selection),
           f"{variant}: each scene needs a description of its actual visual subject")
    if variant == "baseline":
        expect("pack" in metadata and metadata["pack"] is None,
               "baseline must explicitly state absence of a loaded pack")
    else:
        pack = metadata.get("pack")
        expect(isinstance(pack, dict)
               and pack.get("name") == PACK and pack.get("sha256") == PACK_SHA
               and pack.get("preset") == preset,
               "NOISE package name, published SHA-256 or observed preset does not match the test")


def parse_rows(tsv_bytes, metadata, variant, selection):
    with io.StringIO(tsv_bytes.decode("utf-8"), newline="") as stream:
        table = csv.DictReader(stream, delimiter="\t")
        expect(tuple(table.fieldnames or ()) == FIELDS, "unrecognized showcase capture TSV")
        rows = list(table)
    expected = {(scene, str(i)) for scene in selection for i in (1, 2)}
    observed = {(row["scene"], row["repeat"]) for row in rows}
    expect(observed == expected and len(rows) == len(expected),
           f"{variant}: missing, extra or duplicate scene/repeat rows")
    answer = {}
    for row in rows:
        try:
            expect(None not in row and all(item is not None and item.strip() for item in row.values()),
                   "missing capture fields")
            expect(row["variant"] == variant, "variant mismatch")
            expect((int(row["width"]), int(row["height"])) == (metadata["width"], metadata["height"]),
                   "observed capture dimensions do not match the receipt")
            values = [float(row[key]) for key in ("x", "y", "z", "yaw", "pitch", "fov")]
            expect(all(math.isfinite(value) for value in values)
                   and abs(values[4]) <= 90 and 1 < values[5] < 179, "invalid camera pose or FOV")
            expect(0 <= int(row["time"]) < 24000 and row["weather"] in ("clear", "rain", "thunder"),
                   "invalid observed time or weather")
            expect(2 <= int(row["distance"]) <= 32, "invalid observed view distance")
            expect(-(2**63) <= int(row["world_seed"]) < 2**63, "invalid world seed")
            if "view_distance" in metadata["graphics"]:
                expect(int(row["distance"]) == metadata["graphics"]["view_distance"],
                       "observed view distance differs from graphics receipt")
            expect(MIN_WARM_FRAMES <= int(row["warmframes"]) <= 240
                   and int(row["observed_frames"]) >= int(row["warmframes"]),
                   "insufficient completed warm-up renders")
            expect(row["renderer"].startswith("Vulkan ") and "llvmpipe" in row["renderer"].lower(),
                   "active renderer is not the proven CPU Vulkan lane")
        except (ValueError, TypeError) as error:
            raise InvalidEvidence(f"{variant}/{row['scene']}/r{row['repeat']}: {error}") from error
        answer[(row["scene"], int(row["repeat"]))] = row
    return answer


def match_scene(rows):
    anchor = rows[0]
    for row in rows[1:]:
        mismatches = [field for field in PAIR_FIELDS if row[field] != anchor[field]]
        expect(not mismatches, f"{anchor['scene']}: capture receipts disagree in " + ", ".join(mismatches))
    return {field: anchor[field] for field in PAIR_FIELDS}


def bounded_file(path, maximum):
    expect(path.is_file() and not path.is_symlink() and 0 < path.stat().st_size <= maximum,
           f"{path.name}: missing, linked, empty, or too large")
    return path.read_bytes()


def read_receipt(directory, variant, source_commit, preset, selection):
    sidecar = bounded_file(directory / "showcase.json", 128 * 1024)
    tsv = bounded_file(directory / "capture.tsv", 128 * 1024)
    metadata = parse_json(sidecar)
    verify_metadata(metadata, variant, source_commit, preset, selection)
    return Receipt(metadata, parse_rows(tsv, metadata, variant, selection), sidecar, tsv)


def decode_frame(raw, size, label):
    with Image.open(io.BytesIO(raw)) as image:
        expect(image.format == "PNG" and image.size == size and getattr(image, "n_frames", 1) == 1,
               f"{label}: expected a single original PNG at {size[0]}x{size[1]}")
        image.verify()
    with Image.open(io.BytesIO(raw)) as image:
        rgb = image.convert("RGB")
    expect(max(ImageStat.Stat(rgb).stddev) >= 3 and len(rgb.getcolors(128) or range(129)) >= 32,
           f"{label}: flat or blank frame")
    return Frame(raw, rgb, hashlib.sha256(raw).hexdigest())


def repeat_metrics(first, second, weather):
    left, right = first.convert("L"), second.convert("L")
    w, h = left.size
    tile_changes = []
    for ty in range(8):
        for tx in range(8):
            box = (tx*w//8, ty*h//8, (tx+1)*w//8, (ty+1)*h//8)
            tile_changes.append(abs(ImageStat.Stat(left.crop(box)).mean[0]
                                    - ImageStat.Stat(right.crop(box)).mean[0]))
    tile_changes.sort()
    # A missing distant chunk can affect <0.25% of a 720p frame. Scan overlapping
    # native 16px tiles for coherent high-contrast change, including the horizon.
    # No rescaling of evidence. Ignore partial tiles, cover edges with an aligned pass.
    delta = ImageChops.difference(first, second)
    changed = delta.convert("L").point(lambda x: 255 if x >= 64 else 0)
    peak = 0
    for x in {0, 8, w % 16}:
        for y in {0, 8, h % 16}:
            box = (x, y, w - (w-x) % 16, h - (h-y) % 16)
            peak = max(peak, changed.crop(box).reduce(16).getextrema()[1])
    result = {
        "peak_local_changed_fraction": peak / 255,
        "luma_mean_shift": abs(ImageStat.Stat(left).mean[0] - ImageStat.Stat(right).mean[0]),
        "luma_tile_p90_shift": tile_changes[math.ceil(0.90 * len(tile_changes)) - 1],
        "rgb_absolute_mean": sum(ImageStat.Stat(delta).mean) / 3,
    }
    # Keep exposure checks equal. Rain/snow particles and moving streaks create more
    # local variation; do not identify their changes as renderer improvement.
    limits = {"peak_local_changed_fraction": 0.63 if weather in ("rain", "thunder") else 0.375,
              "luma_mean_shift": 5.0, "luma_tile_p90_shift": 12.0,
              "rgb_absolute_mean": 22.0 if weather in ("rain", "thunder") else 16.0}
    return result, limits


def repeat_stability(first, second, weather, label):
    result, limits = repeat_metrics(first.rgb, second.rgb, weather)
    for name in limits:
        expect(result[name] <= limits[name],
               f"{label}: unstable repeat {name} {result[name]:.2f} exceeds {limits[name]:.2f}")
    # Identical bytes are valid if the independent repeat receipts agree. The image
    # resemblance test cannot prove a second render; the game runtime receipts must.
    return {"metrics": {key: round(value, 3) for key, value in result.items()}, "limits": limits}


def native_split(left, right, preset, labels=True):
    expect(left.size == right.size, "split image sizes differ")
    width, height = left.size
    seam = width // 2
    merged = Image.new("RGB", (width, height))
    merged.paste(left.crop((0, 0, seam, height)), (0, 0))
    merged.paste(right.crop((seam, 0, width, height)), (seam, 0))
    draw = ImageDraw.Draw(merged)
    draw.line((seam, 0, seam, height-1), fill=(240, 240, 240))
    if labels:
        for caption, x in (("Vanilla renderer", 9), (f"NOISE 0.3.0 / {preset}", seam+9)):
            bbox = draw.textbbox((x, 7), caption)
            draw.rectangle((bbox[0]-3, bbox[1]-2, bbox[2]+3, bbox[3]+2), fill=(23, 23, 23))
            draw.text((x, 7), caption, fill=(250, 250, 250))
    return merged


def png(image):
    target = io.BytesIO()
    image.save(target, "PNG", optimize=False, compress_level=6)
    return target.getvalue()


def check_and_collect(baseline, noise, selection, source_commit, preset, canary):
    validate_scene_ids(selection, canary)
    expect(SHA.fullmatch(source_commit) and preset in PRESETS, "invalid target SHA or preset")
    roots = {"baseline": baseline, "noise": noise}
    receipts = {v: read_receipt(roots[v], v, source_commit, preset, selection) for v in VARIANTS}
    a, b = [receipts[v].metadata for v in VARIANTS]
    for key in ("width", "height", "fallback_reason", "graphics", "scene_descriptions"):
        expect(a.get(key) == b.get(key), f"paired runtime receipts disagree on {key}")
    size = a["width"], a["height"]
    captures = {}
    seen = {v: {} for v in VARIANTS}
    for scene in selection:
        rows = [receipts[v].rows[(scene, r)] for v in VARIANTS for r in (1, 2)]
        camera = match_scene(rows)
        frames = {}
        for v in VARIANTS:
            for r in (1, 2):
                path = roots[v] / f"{scene}-r{r}.png"
                frame = decode_frame(bounded_file(path, 16 * 1024 * 1024), size, f"{v}/{path.name}")
                expect(seen[v].get(frame.sha256, scene) == scene,
                       f"{v}: identical original bytes reused for different scenes")
                seen[v][frame.sha256] = scene
                frames[v, r] = frame
        stability = {
            v: repeat_stability(frames[v, 1], frames[v, 2], camera["weather"], f"{scene}/{v}")
            for v in VARIANTS
        }
        pair_difference = []
        for r in (1, 2):
            diff = ImageChops.difference(frames["baseline", r].rgb, frames["noise", r].rgb)
            mae = sum(ImageStat.Stat(diff).mean) / 3
            expect(mae >= 0.5, f"{scene}/r{r}: no measurable inter-variant difference")
            pair_difference.append(round(mae, 3))
        captures[scene] = (frames, {
            "description": a["scene_descriptions"][scene],
            "matched_observed_conditions": camera,
            "observed_render_calls": {v: [int(receipts[v].rows[(scene, r)]["observed_frames"])
                                           for r in (1, 2)] for v in VARIANTS},
            "same_variant_repeat_checks": stability,
            "baseline_noise_mae_rgb": pair_difference,
            "visual_review": "pending",
        })
    return receipts, captures, size


def gallery(baseline, noise, output, selection, source_commit, preset, canary=False):
    receipts, captures, size = check_and_collect(baseline, noise, selection, source_commit, preset, canary)
    expect(not output.exists() and not output.is_symlink(),
           "output must be a new directory; refusal prevents mixing runs")
    output.mkdir(parents=True)
    hashes = {}

    def write(name, data):
        path = output / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        hashes[name] = hashlib.sha256(data).hexdigest()

    def write_json(name, data):
        write(name, (json.dumps(data, sort_keys=True, indent=2, allow_nan=False) + "\n").encode())
    for v in VARIANTS:
        write(f"receipts/{v}/showcase.json", receipts[v].sidecar_bytes)
        write(f"receipts/{v}/capture.tsv", receipts[v].tsv_bytes)

    meta = receipts["baseline"].metadata
    header = "Canary: not showcase acceptance" if canary else "Showcase candidates: human review pending"
    resolution = f"{size[0]}×{size[1]}" + (" primary" if size == PRIMARY_SIZE else " measured fallback")
    fallback = meta.get("fallback_reason")
    summary = (
        f"{resolution}. Same declared and observed camera/world settings. "
        "Vanilla-renderer baseline uses a Fabric fixture without Iris or Sodium; right side is active NOISE. "
        "These are hosted Mesa CPU frames, not a graphics-card benchmark. Repeat checks screen for major drift; "
        "they do not establish stationary exposure in every pixel or complete TAA convergence."
    )
    if fallback:
        summary += f" Fallback: {fallback['kind']}, {fallback['measured']} ({fallback['evidence']})."
    sections = []
    rows = {}
    for scene, (frames, row) in captures.items():
        originals = {}
        for v in VARIANTS:
            originals[v] = []
            for r in (1, 2):
                frame = frames[v, r]
                name = f"originals/{scene}/{v}-r{r}.png"
                write(name, frame.original)
                expect(hashes[name] == frame.sha256, "original bytes changed during staging")
                originals[v].append({"path": name, "sha256": frame.sha256})
        splits, diffs = [], []
        for r in (1, 2):
            lhs, rhs = frames["baseline", r].rgb, frames["noise", r].rgb
            split = native_split(lhs, rhs, preset)
            split_name = f"splits/{scene}-r{r}.png"
            diff_name = f"differences/{scene}-r{r}-absolute.png"
            write(split_name, png(split))
            write(diff_name, png(ImageChops.difference(lhs, rhs)))
            splits.append(split_name)
            diffs.append(diff_name)
            if r == 1:
                preview = split.copy()
                preview.thumbnail((640, 360), Image.Resampling.LANCZOS)
                preview_name = f"previews/{scene}.png"
                write(preview_name, png(preview))
        row.update({"originals": originals, "native_splits": splits, "absolute_differences": diffs,
                    "preview": preview_name})
        rows[scene] = row
        write_json(f"scene/{scene}.json", row)
        links = []
        for i in (0, 1):
            links.extend((f'<a href="{originals["baseline"][i]["path"]}">Vanilla r{i+1} original</a>',
                          f'<a href="{originals["noise"][i]["path"]}">NOISE r{i+1} original</a>',
                          f'<a href="{splits[i]}">r{i+1} native split</a>',
                          f'<a href="{diffs[i]}">r{i+1} absolute diff</a>'))
        links.append(f'<a href="scene/{scene}.json">observed evidence</a>')
        sections.append(f"<section><h2>{scene}</h2><p>{html.escape(row['description'])}</p>"
                        f'<a href="{splits[0]}"><img loading="lazy" src="{preview_name}" '
                        f'alt="Preview split of {scene}"></a><p>' + " · ".join(links) + "</p></section>")
    evidence = {
        "status": "canary" if canary else "candidate_pending_human_review",
        "source_commit": source_commit, "minecraft": "26.3", "pack": receipts["noise"].metadata["pack"],
        "width": size[0], "height": size[1], "fallback_reason": fallback,
        "graphics": meta["graphics"], "scenes": rows, "minimum_human_accepted_scenes": MIN_SCENES,
        "summary": summary, "rubric": RUBRIC,
    }
    write_json("evidence.json", evidence)
    rubric = "<ol>" + "".join(f"<li>{html.escape(item)}</li>" for item in RUBRIC) + "</ol>"
    write("index.html", ('<!doctype html><meta charset="utf-8"><title>Minecraft TestLab</title>'
                         f"<main><h1>{header}</h1><p>{html.escape(summary)}</p>{rubric}"
                         + "".join(sections) + "</main>\n").encode())
    (output / "SHA256SUMS.txt").write_text(
        "".join(f"{digest}  {name}\n" for name, digest in sorted(hashes.items())), encoding="utf-8")
    print(f"TESTLAB_SHOWCASE_{'CANARY' if canary else 'CANDIDATES'}={len(captures)}")
    return evidence


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--baseline", type=Path, required=True)
    parser.add_argument("--noise", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--source-commit", required=True)
    parser.add_argument("--scenes", required=True, help="comma-separated, ordered IDs")
    parser.add_argument("--preset", choices=PRESETS, required=True)
    parser.add_argument("--canary", action="store_true", help="early artifacts, not showcase acceptance")
    p = parser.parse_args()
    try:
        gallery(p.baseline, p.noise, p.output, p.scenes.split(","), p.source_commit, p.preset, p.canary)
    except (OSError, ValueError, RuntimeError) as error:
        print(f"TESTLAB_SHOWCASE_REJECTED: {error}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
