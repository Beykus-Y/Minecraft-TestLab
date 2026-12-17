"""Guard tests for the adapter, not game evidence."""
import contextlib
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from run_dedicated import (
    EvidenceError, PROFILE, PROPERTIES, allowed_url, child_markers, get_args,
    standard_digests, game_test_evidence,
)


class DedicatedGuardTests(unittest.TestCase):
    def setUp(self):
        self.profile = json.loads(PROFILE.read_text())

    def test_operator_consent_is_normal_only_and_off_by_default(self):
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit):
                get_args(["normal", "--reports", "not-written"])
            with self.assertRaises(SystemExit):
                get_args(["gametest", "--reports", "not-written", "--fixture", "fixture.jar",
                          "--accept-minecraft-eula"])
        self.assertFalse(get_args(["gametest", "--reports", "not-written",
                                   "--fixture", "fixture.jar"]).accept_minecraft_eula)

    def test_transport_boundaries_and_known_pins(self):
        self.assertTrue(allowed_url(self.profile["server"]["url"]))
        self.assertFalse(allowed_url("http://piston-data.mojang.com/game.jar"))
        self.assertFalse(allowed_url("https://piston-data.mojang.com@untrusted.invalid/game.jar"))
        self.assertFalse(allowed_url("https://someone@github.com/game.jar"))
        self.assertEqual(len(standard_digests(b"minecraft")["sha256"]), 64)

    def test_no_remote_or_rcon_configuration(self):
        for setting in ("server-ip=127.0.0.1", "server-port=0", "online-mode=true",
                        "enable-rcon=false", "enable-query=false", "management-server-enabled=false"):
            self.assertIn(setting + "\n", PROPERTIES)

    def test_strict_server_markers(self):
        self.assertEqual(list(child_markers("[12:03:04] [Server thread/INFO]: Done (1.45s)! For help, type \"help\"",
                                            self.profile)), ["NORMAL_READY"])
        self.assertEqual(list(child_markers("\t- hopperwright 0.1.0-alpha.2", self.profile)),
                         ["MOD_CONFIRMED:hopperwright"])
        self.assertEqual(list(child_markers("\t- hopperwright 0.1.0-alpha.3", self.profile)), [])
        self.assertEqual(list(child_markers("look ready secret=private", self.profile)), [])

    def test_exit_zero_alone_and_failures_are_not_success_envelopes(self):
        with tempfile.TemporaryDirectory() as temporary, patch("run_dedicated.ET.parse") as parsed:
            process = unittest.mock.Mock()
            process.process.wait.return_value = 0
            process.events = set()
            with self.assertRaisesRegex(EvidenceError, "XML"):
                game_test_evidence(process, Path(temporary))
            parsed.assert_not_called()


if __name__ == "__main__":
    unittest.main()
