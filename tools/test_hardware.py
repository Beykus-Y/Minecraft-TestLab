import json
from pathlib import Path
import tempfile
import unittest
import zipfile

from hardware import profiles, queue, settings
from metrics import metrics
from report import evidence, key, report


class HardwareTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.cfg = json.loads((Path(__file__).parents[1]/"benchmark.json").read_text())
        self.jobs = [r for r,spec in queue(self.cfg)]

    def test_intervals(self):
        m = metrics([10_000_000,20_000_000])
        self.assertAlmostEqual(m["fps"], 200/3)
        self.assertEqual(m["median_fps"],75)
        self.assertEqual(m["p50_ms"],10)
        self.assertEqual(m["p99.9_ms"],20)
        for ns in [[],[0],[-1]]:
            with self.assertRaises(ValueError):
                metrics(ns)

    def test_tails(self):
        m = metrics([10_000_000]*990 + [50_000_000]*9 + [150_000_000])
        self.assertEqual(m["p99_ms"],10)
        self.assertEqual(m["p99.9_ms"],50)
        self.assertAlmostEqual(m["low1"],1000/60)
        self.assertAlmostEqual(m["low01"],1000/150)
        self.assertEqual(m["over_50"],1)

    def test_matrix(self):
        self.assertEqual(len(self.jobs),12)
        self.assertEqual(self.jobs[0]["name"],self.jobs[-1]["name"])
        self.assertEqual(key(self.jobs[2]),key(self.jobs[4]))
        for field in ("width","height","api","mode","scene","scale"):
            self.assertNotEqual(key(self.jobs[0]),key(dict(self.jobs[0],**{field:0})))

    def test_broken_zip(self):
        file = self.root/"bad.zip"
        file.write_bytes(b"broken")
        with self.assertRaises(zipfile.BadZipFile):
            profiles(file)

    def test_pack_settings(self):
        self.assertEqual(settings({"A":"X:1 Y","B":"profile.A !Y"},"B"),{"X":"1","Y":"false"})
        with self.assertRaises(ValueError):
            settings({"A":"profile.A"},"A")

    def test_fallback_is_failure(self):
        row = dict(self.jobs[2],status="OK")
        (self.root/"run.log").write_text("LAB_LIMIT=unlimited\nLAB_GPU=RX 5600 XT\nBUILD SUCCESSFUL\n")
        with self.assertRaisesRegex(ValueError,"Iris"):
            evidence(self.root,row,[])

    def test_failed_report(self):
        (self.root/"config.json").write_text(json.dumps(self.cfg))
        path = self.root/"run"
        path.mkdir()
        (path/"run.log").write_text("")
        (path/"job.json").write_text(json.dumps(dict(self.jobs[1],status="FAILED",error="<error>")))
        report(self.root)
        html=(self.root/"index.html").read_text(encoding="utf8")
        self.assertIn("&lt;error&gt;",html)
        self.assertIn("N/A",html)
        self.assertNotIn("fps",json.loads((self.root/"results.json").read_text())["runs"][0])

    def test_missing_sensors(self):
        row = dict(self.jobs[0],status="OK",seconds=1)
        (self.root/"run.log").write_text("LAB_LIMIT=unlimited\nLAB_GPU=RX 5600 XT\nLAB_BEGIN=0\nLAB_END=1000\nBUILD SUCCESSFUL\n")
        (self.root/"frames.csv").write_text("elapsed_ns,frame_ns\n1000000000,1000000000\n")
        self.assertFalse(evidence(self.root,row,[])[1])
        self.assertNotIn("gpu_3d",row)

