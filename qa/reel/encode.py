"""Verify the world and camera receipts before encoding any frames. No retiming filters."""
import csv
import hashlib
import json
import math
import os
from pathlib import Path
import subprocess
from PIL import Image, ImageChops, ImageStat


def require(ok, message):
    if not ok:
        raise ValueError(message)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def encode(scene):
    fps = int(os.environ["PLAYBACK_FPS"])
    width, height = map(int, os.environ["FRAME_SIZE"].split("x"))
    variant = os.environ["VARIANT"]
    require(fps in (12, 24) and (width, height) == (1080, 1920)
            and variant in ("baseline", "noise"), "Unsupported recording settings")
    count = 7 * fps
    profile = Path("build/profiles") / variant
    root = profile / "captures-showcase" / scene
    frames = root / "frames"
    out = Path("build/lens") / scene
    out.mkdir(exist_ok=True, parents=True)
    pack = None
    if variant == "noise":
        pack = json.loads(Path("build/showcase-diagnostics/reel.json").read_text())
        require(digest(profile / "shaderpacks" / pack["name"]) == pack["sha256"], "Wrong shader")
    with (root / "timeline.tsv").open() as f:
        rows = list(csv.DictReader(f, delimiter="\t"))
    require(len(rows) == count and len(list(frames.glob("*.png"))) == count, "Incomplete sequence")
    hashes, motion = [], []
    previous = None
    for i, row in enumerate(rows):
        t = i / (count - 1)
        u = t * (.65 + t * (1.05 - .70 * t))
        if scene == "cave":
            target = (i / fps, 14.2 - 11.6*u, -18.50 + 2.45*u, 6.35 + 4.65*u, 84 + 12*u, -8 + 14*u)
            witness, clock = "sea_lantern", 6700
        else:
            target = (i / fps, 14.7 - 12.35*u, 66.77 + 10.1*u, 11.8 - 6*u, 102 - 21*u, -4 + 19*u)
            witness, clock = "gold_block", 12020
        require(int(row["frame"]) == i and int(row["readback_renders"]) > 0
                and row["weather"] == "clear" and int(row["world_time"]) == clock
                and float(row["fov"]) == 70 and int(row["distance"]) == 20
                and witness in row["witness"] and "llvmpipe" in row["renderer"]
                and all(math.isclose(float(row[key]), expect, abs_tol=.01)
                        for key, expect in zip(("seconds", "x", "y", "z", "yaw", "pitch"), target)),
                f"Invalid camera/world receipt at {i}")
        if pack:
            require(int(row["iris_end"]) > int(row["iris_start"]) >=
                    (int(rows[i-1]["iris_end"]) if i else 48), "Invalid shader timeline")
        path = frames / f"frame-{i:04d}.png"
        with Image.open(path) as raw:
            require(raw.format == "PNG" and raw.size == (width, height), "Unexpected raw frame")
            thumb = raw.convert("L").resize((108, 192))
            require(ImageStat.Stat(thumb).stddev[0] > 4, "Blank frame")
            if previous is not None:
                motion.append(ImageStat.Stat(ImageChops.difference(thumb, previous)).mean[0])
            previous = thumb
            hashes.append(digest(path))
    require(len(set(hashes)) == count and min(motion) > .05, "Stalled sequence")
    film = out / (scene + ".mp4")
    subprocess.run(["ffmpeg", "-v", "error", "-nostdin", "-n", "-framerate", str(fps),
                    "-start_number", "0", "-i", str(frames / "frame-%04d.png"),
                    "-an", "-c:v", "libx264", "-threads", "2", "-preset", "medium",
                    "-pix_fmt", "yuv420p", "-crf", "14", "-movflags", "+faststart", str(film)], check=True)
    stream, = json.loads(subprocess.check_output(
        ["ffprobe", "-v", "error", "-count_frames", "-show_streams", "-of", "json", str(film)]))["streams"]
    require(stream["codec_name"] == "h264" and stream["pix_fmt"] == "yuv420p"
            and (stream["width"], stream["height"]) == (width, height)
            and int(stream["nb_read_frames"]) == count and stream["avg_frame_rate"] == f"{fps}/1"
            and abs(float(stream["duration"]) - 7) < .001, "Decoded MP4 mismatch")
    receipt = dict(commit=os.environ["TESTLAB_COMMIT"], run=os.environ["GITHUB_RUN_ID"],
                   scene=scene, minecraft="26.3", seed=3481952263, variant=variant, pack=pack,
                   renderer=rows[0]["renderer"], width=width, height=height, warmups=48,
                   playback_fps=fps, duration_seconds=7, frames=count,
                   note="Offline playback rate, not benchmark FPS. Frozen world; Iris advances per render.",
                   min_adjacent_thumbnail_delta=min(motion), frame_sha256=hashes, mp4_sha256=digest(film))
    (out / "recording.json").write_text(json.dumps(receipt, indent=2) + "\n")
    (out / "timeline.tsv").write_bytes((root / "timeline.tsv").read_bytes())
    print("TESTLAB_ENCODED", count, "frames", digest(film))


if __name__ == "__main__":
    encode("cave")
    encode("sunset")
