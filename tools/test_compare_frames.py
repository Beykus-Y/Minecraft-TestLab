"""Synthetic comparator tests only, never used as game evidence."""
import csv
from pathlib import Path
import tempfile
import unittest

from PIL import Image
from compare_frames import FIELDS, SIZE, compare, compose


def artificial_frame(offset):
    width, height = SIZE
    linear = bytes(v for y in range(height) for x in range(width)
                   for v in ((x + offset) % 256, (y + offset) % 256, (x + y + offset) % 256))
    return Image.frombytes("RGB", SIZE, linear)


class ComparisonTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.vanilla = self.root / "baseline"
        self.noise = self.root / "noise"
        self.gallery = self.root / "gallery"
        self.vanilla.mkdir()
        self.noise.mkdir()

    def fixture(self, path, variant, image, yaw="-12"):
        image.save(path / "plains.png")
        with (path / "capture.tsv").open("w", newline="", encoding="utf-8") as file:
            table = csv.writer(file, delimiter="\t")
            table.writerow(FIELDS)
            table.writerow(("plains", "0.5", "6.0", "9.5", yaw, "12", "3000", "clear",
                            "70", "5", "24", "llvmpipe testcase", "Stone sentinel", "25", variant))

    def test_split_pixels_and_byte_preservation(self):
        before, after = artificial_frame(0), artificial_frame(32)
        self.fixture(self.vanilla, "baseline", before)
        self.fixture(self.noise, "noise", after)
        compare(self.vanilla, self.noise, self.gallery, "plains")
        with Image.open(self.gallery / "plains-split.png") as split:
            self.assertEqual(split.size, SIZE)
            self.assertEqual(split.getpixel((319, 240)), before.getpixel((319, 240)))
            self.assertEqual(split.getpixel((320, 240)), (255, 255, 255))
            self.assertEqual(split.getpixel((321, 240)), after.getpixel((321, 240)))
        self.assertEqual((self.gallery / "plains-vanilla.png").read_bytes(),
                         (self.vanilla / "plains.png").read_bytes())
        self.assertEqual((self.gallery / "plains-noise.png").read_bytes(),
                         (self.noise / "plains.png").read_bytes())

    def test_reject_different_pose(self):
        self.fixture(self.vanilla, "baseline", artificial_frame(0))
        self.fixture(self.noise, "noise", artificial_frame(32), yaw="-11")
        with self.assertRaisesRegex(ValueError, "Unmatched"):
            compare(self.vanilla, self.noise, self.gallery, "plains")

    def test_reject_identical_and_flat_frames(self):
        self.fixture(self.vanilla, "baseline", artificial_frame(0))
        self.fixture(self.noise, "noise", artificial_frame(0))
        with self.assertRaisesRegex(ValueError, "no meaningful"):
            compare(self.vanilla, self.noise, self.gallery, "plains")
        self.fixture(self.noise, "noise", Image.new("RGB", SIZE))
        with self.assertRaisesRegex(ValueError, "flat/blank"):
            compare(self.vanilla, self.noise, self.gallery, "plains")

    def test_reject_missing_scene(self):
        self.fixture(self.vanilla, "baseline", artificial_frame(0))
        self.fixture(self.noise, "noise", artificial_frame(32))
        with self.assertRaisesRegex(ValueError, "missing"):
            compare(self.vanilla, self.noise, self.gallery, "all")


if __name__ == "__main__":
    unittest.main()
