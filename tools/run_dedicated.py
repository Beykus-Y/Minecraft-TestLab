#!/usr/bin/env python3
"""Boot a fixed, checksum-pinned Fabric profile and retain only safe evidence."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import queue
import re
import shutil
import signal
import subprocess
import tempfile
import threading
import time
from urllib.parse import urlparse
from urllib.request import Request, urlopen
import xml.etree.ElementTree as ET
from zipfile import ZipFile

PROFILE = Path(__file__).resolve().parents[1] / "profiles" / "dedicated-26.4.json"
PROPERTIES = (
    "server-ip=127.0.0.1\nserver-port=0\nonline-mode=true\nenforce-secure-profile=true\n"
    "enable-rcon=false\nenable-query=false\nmanagement-server-enabled=false\n"
    "enable-status=false\nwhite-list=true\nenforce-whitelist=true\n"
    "level-type=minecraft:flat\nlevel-seed=1\nview-distance=3\nsimulation-distance=3\n"
)
GAME_RECIPE = "minecraft:stone_slab_from_stone_stonecutting"
MACHINE = "hopperwright:automatic_stonecutter"
WORLD_POS = "16384 100 16384"
DOWNLOAD_HOSTS = {
    "piston-meta.mojang.com", "piston-data.mojang.com", "meta.fabricmc.net",
    "maven.fabricmc.net", "github.com", "release-assets.githubusercontent.com",
    "objects.githubusercontent.com",
}
LOG_PREFIX = r"^\[[\d:]+\] \[[^]]+/(?:INFO|WARN|ERROR)\]: "


class EvidenceError(Exception):
    """Structured failure whose message contains no child stdout or paths."""


def check(condition, reason):
    if not condition:
        raise EvidenceError(reason)


def standard_digests(data):
    return {"sha1": hashlib.sha1(data, usedforsecurity=False).hexdigest(),
            "sha256": hashlib.sha256(data).hexdigest()}


def allowed_url(url):
    parsed = urlparse(url)
    return (parsed.scheme == "https" and parsed.hostname in DOWNLOAD_HOSTS
            and parsed.username is None and parsed.password is None)


def fetch(pin, maximum):
    uri = pin["url"]
    check(allowed_url(uri), "unapproved input download endpoint")
    with urlopen(Request(uri, headers={"User-Agent": "Minecraft-TestLab-server/0.1.0"}),
                 timeout=35) as response:
        check(allowed_url(response.geturl()), "unexpected redirected download endpoint")
        data = response.read(maximum + 1)
    check(0 < len(data) <= maximum, "input exceeded the per-file size bound or was empty")
    if "size" in pin:
        check(len(data) == pin["size"], "input size differs from the declared size")
    digests = standard_digests(data)
    for name in ("sha1", "sha256"):
        if name in pin:
            check(digests[name] == pin[name], f"published input {name} mismatch")
    return data, digests


def verify_mod_jar(path, pin):
    with ZipFile(path) as jar:
        identity = jar.getinfo("fabric.mod.json")
        check(identity.file_size <= 256 * 1024, "oversized Fabric mod descriptor")
        declared = json.loads(jar.read(identity))
    check(declared["id"] == pin["id"] and declared["version"] == pin["version"],
          "published Fabric mod descriptor did not match profile")


def verify_profile_inputs(work, profile):
    metadata_bytes, meta_digest = fetch(profile["mojang_version_metadata"], 256 * 1024)
    metadata = json.loads(metadata_bytes)
    server_pin = profile["server"]
    official = metadata["downloads"]["server"]
    check(metadata["id"] == profile["minecraft"]
          and metadata["javaVersion"]["majorVersion"] == profile["java"]
          and all(official[field] == server_pin[field] for field in ("url", "sha1", "size")),
          "official Mojang version metadata does not attest the chosen server")
    receipts = {"mojang_version_metadata": meta_digest, "mods": {}}
    for key in ("server", "launcher"):
        pin = profile[key]
        payload, digest = fetch(pin, 128 * 1024 * 1024 if key == "server" else 4 * 1024 * 1024)
        (work / pin["name"]).write_bytes(payload)
        receipts[key] = digest
    for pin in profile["mods"]:
        payload, digest = fetch(pin, 12 * 1024 * 1024)
        path = work / "mods" / pin["name"]
        path.write_bytes(payload)
        verify_mod_jar(path, pin)
        receipts["mods"][pin["id"]] = {"version": pin["version"], "sha256": digest["sha256"]}
    return receipts


def child_markers(line, profile):
    """Map only recognized game output to fixed strings; never export raw logs."""
    line = line.strip()
    if re.fullmatch(LOG_PREFIX
                    + rf'Loading Minecraft {re.escape(profile["minecraft"])} with Fabric Loader {re.escape(profile["loader"])}',
                    line):
        yield "FABRIC_VERSION_CONFIRMED"
    for mod in profile["mods"]:
        if line == f'- {mod["id"]} {mod["version"]}':
            yield f'MOD_CONFIRMED:{mod["id"]}'
    if re.fullmatch(LOG_PREFIX + r'Starting Minecraft server on 127\.0\.0\.1:0', line):
        yield "NORMAL_LOOPBACK_BIND"
    if re.fullmatch(LOG_PREFIX + r'Done \([\d.,]+s\)! For help, type "help"', line):
        yield "NORMAL_READY"
    if line == "TESTLAB_GAMETEST_HOPPER_CONTAINER" or re.fullmatch(
            LOG_PREFIX + r'\[STDOUT\]: TESTLAB_GAMETEST_HOPPER_CONTAINER', line):
        yield "GAMETEST_HOPPER_CONTAINER"
    if line == "TESTLAB_GAMETEST_MOD_COMMAND_PASSED" or re.fullmatch(
            LOG_PREFIX + r'\[STDOUT\]: TESTLAB_GAMETEST_MOD_COMMAND_PASSED', line):
        yield "GAMETEST_COMMAND_RETURNED"
    if re.search(r"PackOrigin minecraft:stone_slab_from_stone_stonecutting \| static winner: vanilla(?: \||$)", line):
        yield "PACKORIGIN_STATIC_VANILLA"
    if "PackOrigin live evidence: STATIC_MATCH | effective origin: unknown" in line:
        yield "PACKORIGIN_RUNTIME_MATCH"
    if re.fullmatch(LOG_PREFIX + r'(?:System chat: )?\[Server\] TESTLAB_DD_CHUNK_READY', line):
        yield "NORMAL_CHUNK_LOADED"
    if re.fullmatch(LOG_PREFIX + r'(?:System chat: )?\[Server\] TESTLAB_DD_HOPPER_VERIFIED', line):
        yield "NORMAL_HOPPER_BLOCK"
    if re.fullmatch(LOG_PREFIX + r'Stopping server', line):
        yield "NORMAL_STOPPING"
    if "You need to agree to the EULA in order to run the server" in line:
        yield "EULA_GATE_REPORTED"
    if "Failed to setup fabric server" in line:
        yield "FABRIC_BOOTSTRAP_ERROR"
    if "failed to start the minecraft server" in line.lower():
        yield "SERVER_STARTUP_ERROR"


class Probe:
    def __init__(self, process, profile, logfile):
        self.process = process
        self.profile = profile
        self.logfile = logfile
        self.events = set()
        self.pending = queue.Queue()
        self.reader = threading.Thread(target=self._read, daemon=True)
        self.reader.start()

    def _read(self):
        try:
            with self.logfile.open("w", encoding="utf-8") as handle:
                for line in self.process.stdout:
                    for marker in child_markers(line, self.profile):
                        self.events.add(marker)
                        handle.write(marker + "\n")
                        handle.flush()
                        print(marker, flush=True)
                        self.pending.put(marker)
        finally:
            self.pending.put(None)

    def send(self, command):
        self.process.stdin.write(command + "\n")
        self.process.stdin.flush()

    def await_marker(self, wanted, duration):
        end = time.monotonic() + duration
        while wanted not in self.events:
            left = end - time.monotonic()
            if left <= 0:
                return False
            try:
                marker = self.pending.get(timeout=left)
            except queue.Empty:
                return False
            if marker is None:
                return wanted in self.events
            if marker in {"EULA_GATE_REPORTED", "FABRIC_BOOTSTRAP_ERROR", "SERVER_STARTUP_ERROR"}:
                return False
        return True

    def stop(self):
        if self.process.poll() is not None:
            return
        try:
            os.killpg(self.process.pid, signal.SIGTERM)
        except ProcessLookupError:
            return
        try:
            self.process.wait(timeout=8)
        except subprocess.TimeoutExpired:
            try:
                os.killpg(self.process.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            self.process.wait(timeout=6)


def ensure_reports(profile, probe):
    mandatory = {"FABRIC_VERSION_CONFIRMED", *(f'MOD_CONFIRMED:{mod["id"]}' for mod in profile["mods"])}
    check(mandatory <= probe.events, "missing launched Minecraft/Fabric version or installed mod marker")


def game_test_evidence(probe, work):
    exit_code = probe.process.wait(timeout=185)
    probe.reader.join(timeout=10)
    check(exit_code == 0, "Fabric dedicated GameTest did not exit successfully")
    eula_file = work / "eula.txt"
    check(not eula_file.exists() or not re.search(r"^\s*eula\s*=\s*true\s*$",
          eula_file.read_text(encoding="utf-8"), flags=re.IGNORECASE | re.MULTILINE),
          "GameTest unexpectedly had an accepted EULA file; no acceptance assumed")
    xml = work / "gametest.xml"
    check(xml.is_file() and xml.stat().st_size <= 1024 * 1024, "missing or excessive GameTest XML")
    root = ET.parse(xml).getroot()
    testcases = list(root.iter("testcase"))
    check(bool(testcases) and all(t.find("failure") is None and t.find("error") is None
                                  and t.find("skipped") is None for t in testcases),
          "GameTest report showed no successful required case")
    check({"GAMETEST_HOPPER_CONTAINER", "GAMETEST_COMMAND_RETURNED",
           "PACKORIGIN_STATIC_VANILLA", "PACKORIGIN_RUNTIME_MATCH"} <= probe.events,
          "GameTest report lacked actual pinned mod behavior/command evidence")
    return {"testcases": len(testcases), "exit_code": exit_code,
            "eula_acceptance_written": False, "normal_server_listener_tested": False}


def normal_evidence(probe):
    check(probe.await_marker("NORMAL_READY", 155), "normal server never reported its ready marker")
    check("NORMAL_LOOPBACK_BIND" in probe.events, "normal server loopback bind marker absent")
    probe.send("forceload add 16384 16384")
    for _ in range(25):
        probe.send(f"execute if loaded {WORLD_POS} run say TESTLAB_DD_CHUNK_READY")
        if probe.await_marker("NORMAL_CHUNK_LOADED", 1.0):
            break
    check("NORMAL_CHUNK_LOADED" in probe.events, "test chunk did not load from the normal server console")
    probe.send(f"setblock {WORLD_POS} {MACHINE}")
    probe.send(f"execute if block {WORLD_POS} {MACHINE} run say TESTLAB_DD_HOPPER_VERIFIED")
    check(probe.await_marker("NORMAL_HOPPER_BLOCK", 10), "Hopperwright block not visible in loaded server world")
    probe.send(f"packorigin recipe {GAME_RECIPE}")
    check(probe.await_marker("PACKORIGIN_STATIC_VANILLA", 10)
          and probe.await_marker("PACKORIGIN_RUNTIME_MATCH", 10),
          "PackOrigin console produced no expected live recipe report")
    probe.send("stop")
    check(probe.await_marker("NORMAL_STOPPING", 20), "normal server did not acknowledge stop")
    exit_code = probe.process.wait(timeout=40)
    probe.reader.join(timeout=6)
    check(exit_code == 0, "normal server did not exit zero after its stop message")
    return {"exit_code": exit_code, "bind": "127.0.0.1", "port_selection": "kernel ephemeral",
            "online_mode": True, "remote_players_tested": False}


def get_args(arguments=None):
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("mode", choices=("gametest", "normal"))
    cli.add_argument("--accept-minecraft-eula", action="store_true",
                     help="Normal mode only; affirm the Minecraft EULA for this ephemeral run")
    cli.add_argument("--fixture", type=Path, help="Local built TestLab fixture JAR (GameTest only)")
    cli.add_argument("--reports", type=Path, required=True)
    args = cli.parse_args(arguments)
    if args.mode == "normal" and not args.accept_minecraft_eula:
        cli.error("Normal mode requires operator acceptance: https://www.minecraft.net/eula")
    if args.mode == "normal" and args.fixture:
        cli.error("The normal mode never loads a GameTest fixture")
    if args.mode == "gametest" and (args.accept_minecraft_eula or not args.fixture):
        cli.error("GameTest requires --fixture and does not accept an EULA flag")
    return args


def on_terminate(*_):
    raise InterruptedError()


def run(args):
    profile = json.loads(PROFILE.read_text(encoding="utf-8"))
    report_dir = args.reports.resolve()
    report_dir.mkdir(exist_ok=True, parents=True)
    marker_log = report_dir / "diagnostic-markers.log"
    marker_log.write_text("TESTLAB_SERVER_ADAPTER_STARTED\n", encoding="utf-8")
    sha = os.environ.get("TESTLAB_COMMIT", "")
    report = {"profile": profile["profile"], "minecraft": profile["minecraft"],
              "fabric_loader": profile["loader"], "java": profile["java"], "mode": args.mode,
              "source_commit": sha if re.fullmatch("[0-9a-f]{40}", sha) else None,
              "result": "failed", "evidence": None}
    probe = None
    status = 1
    try:
        version = subprocess.run(["java", "-version"], check=True, capture_output=True,
                                 text=True, timeout=10).stderr
        check(re.search(r'version "25(?:[.+-]|")', version), "this profile requires Java 25")
        with tempfile.TemporaryDirectory(prefix="testlab-dedicated-") as directory:
            work = Path(directory)
            (work / "mods").mkdir()
            report["inputs"] = verify_profile_inputs(work, profile)
            (work / "server.properties").write_text(PROPERTIES, encoding="utf-8")
            cmd = ["java", "-Xmx2G", "-Dfabric.installer.server.gameJar=" + str(work / profile["server"]["name"])]
            if args.mode == "gametest":
                fixture = args.fixture.resolve(strict=True)
                shutil.copyfile(fixture, work / "mods" / "testlab-fixture.jar")
                cmd += ["-Dfabric-api.gametest",
                        "-Dfabric-api.gametest.report-file=" + str(work / "gametest.xml")]
            else:
                (work / "eula.txt").write_text("eula=true\n", encoding="utf-8")
            cmd += ["-jar", profile["launcher"]["name"], "nogui"]
            process = subprocess.Popen(cmd, cwd=work, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                       stderr=subprocess.STDOUT, text=True, encoding="utf-8",
                                       errors="replace", start_new_session=True)
            probe = Probe(process, profile, marker_log)
            # External job timeout cancels only this child process tree.
            previous = signal.signal(signal.SIGTERM, on_terminate)
            try:
                evidence = game_test_evidence(probe, work) if args.mode == "gametest" else normal_evidence(probe)
                ensure_reports(profile, probe)
                report["evidence"] = evidence
                report["result"] = "passed"
                status = 0
            finally:
                signal.signal(signal.SIGTERM, previous)
                probe.stop()
                probe.reader.join(timeout=5)
    except EvidenceError as exc:
        report["failure"] = str(exc)
    except (OSError, ValueError, subprocess.SubprocessError, ET.ParseError) as exc:
        report["failure"] = f"verified run ended with {type(exc).__name__}"
    finally:
        if probe is not None:
            report["observed_markers"] = sorted(probe.events)
        (report_dir / "evidence.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    if status:
        print(report["failure"], flush=True)
    else:
        print(f"TESTLAB_DEDICATED_PROOF_PASSED={args.mode}", flush=True)
    return status


if __name__ == "__main__":
    raise SystemExit(run(get_args()))
