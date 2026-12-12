"""Synthetic tests for the comparator; there is no Minecraft frame evidence here."""
import csv
import hashlib
import io
import json
from pathlib import PurePosixPath
import unittest

from PIL import Image, ImageChops

from compare_showcase import (
    FIELDS, PACK, PACK_SHA, PRIMARY_SIZE, InvalidEvidence, decode_frame, gallery,
    match_scene, native_split, parse_rows, png, repeat_stability, verify_metadata,
)

COMMIT = "ab" * 20
SCENES = ("forest", "shore", "night", "storm", "sunset", "cave")


def metadata(variant, size=PRIMARY_SIZE, fallback=None):
    return {
        "schema": 1, "source_commit": COMMIT, "minecraft": "26.3", "variant": variant,
        "width": size[0], "height": size[1], "fallback_reason": fallback,
        "graphics": {"simulation_distance": 5, "view_distance": 5, "frame_delta": 1},
        "pack": None if variant == "baseline" else {"name": PACK, "sha256": PACK_SHA, "preset": "MEDIUM"},
        "scene_descriptions": {scene: "A synthetic checker only tests processing, not gameplay."
                               for scene in SCENES},
    }


def tsv(variant, scenes=SCENES, observed=51, repeat_weather=None):
    buffer = io.StringIO(newline="")
    writer = csv.writer(buffer, delimiter="\t")
    writer.writerow(FIELDS)
    for scene in scenes:
        for i in (1, 2):
            writer.writerow(
                (scene, i, 1, 2, 3, 10, 5, 4000,
                 repeat_weather if i == 2 and repeat_weather else "clear", 70, 5,
                 *PRIMARY_SIZE, 48, "Vulkan 1.4.318 Mesa llvmpipe", 42, "stone",
                 observed, variant))
    return buffer.getvalue().encode()


def artificial(offset=0):
    # Repeated grayscale ramp: more than 128 colors, not a game image.
    ramp = bytes((x + offset) % 256 for x in range(PRIMARY_SIZE[0]))
    return Image.frombytes("L", PRIMARY_SIZE, ramp * PRIMARY_SIZE[1]).convert("RGB")


class MemoryPath:
    def __init__(self, path, files, directories):
        self.path = PurePosixPath(path)
        self.files = files
        self.directories = directories

    def __truediv__(self, part):
        return MemoryPath(self.path / part, self.files, self.directories)

    @property
    def name(self):
        return self.path.name

    @property
    def parent(self):
        return MemoryPath(self.path.parent, self.files, self.directories)

    def exists(self):
        return self.path in self.files or self.path in self.directories

    def is_file(self):
        return self.path in self.files

    def is_symlink(self):
        return False

    def stat(self):
        from types import SimpleNamespace
        return SimpleNamespace(st_size=len(self.files[self.path]))

    def read_bytes(self):
        return self.files[self.path]

    def write_bytes(self, data):
        self.files[self.path] = data

    def write_text(self, text, encoding="utf-8"):
        self.write_bytes(text.encode(encoding))

    def mkdir(self, **_):
        self.directories.add(self.path)


class ShowcaseTests(unittest.TestCase):
    def test_strict_resolution_and_scope(self):
        for size in ((640, 360), (960, 540), (854, 480)):
            with self.subTest(size=size), self.assertRaises(InvalidEvidence):
                verify_metadata(metadata("noise", size), "noise", COMMIT, "MEDIUM", SCENES)
        fallback = {"kind": "timeout", "measured": "720p exceeded the 12-minute job limit",
                    "evidence": "https://github.com/Beykus-Y/Minecraft-TestLab/actions/runs/123/job/456"}
        verify_metadata(metadata("noise", (960, 540), fallback),
                        "noise", COMMIT, "MEDIUM", SCENES)
        with self.assertRaisesRegex(InvalidEvidence, "source commit"):
            verify_metadata(metadata("noise"), "noise", "cd"*20, "MEDIUM", SCENES)
        with self.assertRaisesRegex(InvalidEvidence, "preset"):
            verify_metadata(metadata("noise"), "noise", COMMIT, "HIGH", SCENES)

    def test_rejects_pose_or_weather_mismatch_and_uncounted_frames(self):
        a = parse_rows(tsv("baseline"), metadata("baseline"), "baseline", SCENES)
        b = parse_rows(tsv("noise", repeat_weather="rain"), metadata("noise"), "noise", SCENES)
        with self.assertRaisesRegex(InvalidEvidence, "weather"):
            match_scene([a["forest", 1], b["forest", 2]])
        with self.assertRaisesRegex(InvalidEvidence, "completed"):
            parse_rows(tsv("noise", observed=47), metadata("noise"), "noise", SCENES)
        drift = dict(a["forest", 1], yaw="10.01")
        with self.assertRaisesRegex(InvalidEvidence, "yaw"):
            match_scene([a["forest", 1], drift])

    def test_repeat_detects_exposure_shift_not_just_identical_dimensions(self):
        original = artificial()
        raised = original.point(lambda x: min(255, x+20))
        a = decode_frame(png(original), PRIMARY_SIZE, "original")
        b = decode_frame(png(raised), PRIMARY_SIZE, "raised")
        repeat_stability(a, a, "thunder", "stationary")
        with self.assertRaisesRegex(InvalidEvidence, "unstable repeat"):
            repeat_stability(a, b, "thunder", "different exposure")

    def test_local_horizon_hole_is_rejected_even_with_small_global_change(self):
        image = artificial()
        original = decode_frame(png(image), PRIMARY_SIZE, "original")
        image.paste((245, 245, 245), (268, 236, 284, 252))  # straddles the native grid
        hole = decode_frame(png(image), PRIMARY_SIZE, "hole")
        with self.assertRaisesRegex(InvalidEvidence, "peak_local_changed_fraction"):
            repeat_stability(original, hole, "clear", "lost distant terrain")

    def test_sparse_weather_motion_is_not_a_terrain_hole(self):
        image = artificial()
        original = decode_frame(png(image), PRIMARY_SIZE, "original")
        for x in range(0, image.width, 32):
            image.paste((235, 235, 235), (x, 200, x+1, 260))
        rain = decode_frame(png(image), PRIMARY_SIZE, "rain")
        repeat_stability(original, rain, "thunder", "streaks")

    def test_split_is_native_not_two_thumbnails(self):
        before, after = artificial(), artificial(40)
        split = native_split(before, after, "MEDIUM", labels=False)
        self.assertEqual(split.size, PRIMARY_SIZE)
        self.assertEqual(split.getpixel((639, 350)), before.getpixel((639, 350)))
        self.assertEqual(split.getpixel((640, 350)), (240, 240, 240))
        self.assertEqual(split.getpixel((641, 350)), after.getpixel((641, 350)))
        self.assertEqual(split.getpixel((1200, 350)), after.getpixel((1200, 350)))

    def test_complete_gallery_hashes_and_exact_separate_originals(self):
        files, directories = {}, set()
        paths = {v: MemoryPath(v, files, directories) for v in ("baseline", "noise", "output")}
        for variant in ("baseline", "noise"):
            root = paths[variant]
            (root/"capture.tsv").write_bytes(tsv(variant))
            (root/"showcase.json").write_text(json.dumps(metadata(variant)))
            for index, scene in enumerate(SCENES):
                raw = png(artificial(index * 9 + (32 if variant == "noise" else 0)))
                for repeat in (1, 2):
                    (root/f"{scene}-r{repeat}.png").write_bytes(raw)
        with self.assertRaisesRegex(InvalidEvidence, "at least six"):
            gallery(paths["baseline"], paths["noise"], paths["output"], ["forest"], COMMIT, "MEDIUM")
        report = gallery(paths["baseline"], paths["noise"], paths["output"], SCENES, COMMIT, "MEDIUM")
        self.assertEqual(report["status"], "candidate_pending_human_review")
        self.assertEqual(set(report["scenes"]), set(SCENES))
        p = paths["output"]
        before = (p/"originals/forest/baseline-r1.png").read_bytes()
        after = (p/"originals/forest/noise-r1.png").read_bytes()
        self.assertEqual(before, (paths["baseline"]/"forest-r1.png").read_bytes())
        self.assertEqual(after, (paths["noise"]/"forest-r1.png").read_bytes())
        diff = Image.open(io.BytesIO((p/"differences/forest-r1-absolute.png").read_bytes())).convert("RGB")
        expected = ImageChops.difference(Image.open(io.BytesIO(before)), Image.open(io.BytesIO(after)))
        self.assertIsNone(ImageChops.difference(diff, expected).getbbox())
        emitted = (p/"SHA256SUMS.txt").read_bytes().decode().splitlines()
        for line in emitted:
            digest, name = line.split("  ", 1)
            self.assertEqual(digest, hashlib.sha256((p/name).read_bytes()).hexdigest())

    def test_missing_repeat_rejects_before_writing_gallery(self):
        files, directories = {}, set()
        a, b, out = [MemoryPath(v, files, directories) for v in ("baseline", "noise", "out")]
        for variant, root in (("baseline", a), ("noise", b)):
            (root/"capture.tsv").write_bytes(tsv(variant, ("forest",)))
            (root/"showcase.json").write_text(json.dumps(metadata(variant)))
            (root/"forest-r1.png").write_bytes(png(artificial()))
        with self.assertRaisesRegex(InvalidEvidence, "forest-r2.png"):
            gallery(a, b, out, ("forest",), COMMIT, "MEDIUM", canary=True)
        self.assertFalse(out.exists())


if __name__ == "__main__":
    unittest.main()
