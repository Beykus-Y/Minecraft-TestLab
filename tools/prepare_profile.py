#!/usr/bin/env python3
"""Materialize only the selected, checksum-pinned public inputs."""
import argparse
import hashlib
from pathlib import Path
import urllib.request
from zipfile import ZIP_DEFLATED, ZipFile

PINS = {
    "iris.jar": (
        "https://cdn.modrinth.com/data/YL57xq9U/versions/fvZhQOqk/iris-fabric-1.12.3%2Bmc26.3.jar",
        "b05f37e8820296bdfcedd79951bc2ed47703289a9c6752d41ec2b533423b15b9"),
    "sodium.jar": (
        "https://cdn.modrinth.com/data/AANobbMI/versions/WpLMZKBh/sodium-fabric-0.9.4%2Bmc26.3.jar",
        "eaabe835d00c45d27fecdaeb41f4a1d8b2152882619f8732b0f4a8c79667462f"),
    "source.zip": (
        "https://codeload.github.com/Beykus-Y/NOISE-Shaders/zip/802302a11e6618b6f77b52d8a07ba5b034925fa7",
        "3ebb0476f7e43e8cd4b8bdd64b1a39df7d65e15ff8f0cd4935bb15b434fefdd0")
}
PACK = "NOISE-0.4.0-shadowcomp-802302a1.zip"


def fetch(target, pin):
    url, digest = pin
    target.parent.mkdir(parents=True, exist_ok=True)
    if target.is_file() and hashlib.sha256(target.read_bytes()).hexdigest() == digest:
        return
    with urllib.request.urlopen(urllib.request.Request(url, headers={
        "User-Agent": "Minecraft-TestLab/0.1.0"
    }), timeout=45) as response:
        payload = response.read(16 * 1024 * 1024 + 1)
    if len(payload) > 16 * 1024 * 1024 or hashlib.sha256(payload).hexdigest() != digest:
        raise ValueError(f"{target.name}: invalid SHA-256 or size")
    target.write_bytes(payload)


def configure(variant, preset):
    root = Path("build/profile-input") / variant
    root.mkdir(parents=True, exist_ok=True)
    (root / "options.txt").write_text(
        "preferredGraphicsBackend:opengl\n"
        "renderDistance:5\nsimulationDistance:5\nenableVsync:false\n"
        "fullscreen:false\nfov:0.0\nlang:en_us\nsoundCategory_master:0.0\n",
        encoding="utf-8")
    if variant == "baseline":
        return
    for name in ("iris.jar", "sodium.jar"):
        fetch(Path("build/pins") / name, PINS[name])
    config = root / "config"
    config.mkdir(exist_ok=True)
    (config / "iris.properties").write_text(
        f"enableShaders={str(variant == 'noise').lower()}\n"
        + (f"shaderPack={PACK}\n" if variant == "noise" else ""),
        encoding="utf-8")
    if variant != "noise":
        return
    pack = root / "shaderpacks" / PACK
    source = Path("build/pins/noise-source.zip")
    fetch(source, PINS["source.zip"])
    pack.parent.mkdir(parents=True, exist_ok=True)
    prefix = "NOISE-Shaders-802302a11e6618b6f77b52d8a07ba5b034925fa7/"
    with ZipFile(source) as incoming, ZipFile(pack, "w", ZIP_DEFLATED) as outgoing:
        for entry in sorted(incoming.namelist()):
            if entry.startswith(prefix + "shaders/") and not entry.endswith("/"):
                outgoing.writestr(entry.removeprefix(prefix), incoming.read(entry))
    (root / "shader-source.txt").write_text(
        "802302a11e6618b6f77b52d8a07ba5b034925fa7\n" + hashlib.sha256(pack.read_bytes()).hexdigest() + "\n",
        encoding="utf-8")

    with ZipFile(pack) as archive:
        options = archive.read("shaders/shaders.properties").decode("utf-8")
        line = next((line for line in options.splitlines()
                     if line.startswith(f"profile.{preset}=")), None)
    if line is None:
        raise ValueError(f"Preset {preset!r} is absent from the pinned pack")
    settings = {}
    for entry in line.split("=", 1)[1].split():
        key, value = entry.split(":", 1)
        if not key.replace("_", "").isalnum() or key in settings:
            raise ValueError("Invalid shader preset setting")
        settings[key] = value
    profile = "".join(f"{key}={value}\n" for key, value in sorted(settings.items()))
    pack.with_name(PACK + ".txt").write_text(profile, encoding="utf-8")
    (root / "requested-preset.txt").write_text(f"{preset}\n{profile}", encoding="utf-8")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("variant", choices=("baseline", "noise", "iris-off"))
    cli.add_argument("preset", choices=("POTATO", "LOW", "MEDIUM", "BALANCED", "HIGH", "ULTRA"))
    args = cli.parse_args()
    configure(args.variant, args.preset)
