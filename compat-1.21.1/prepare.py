#!/usr/bin/env python3
"""Stage checksum-verified publisher artifacts and prove real-client outcomes."""
import argparse
import hashlib
from pathlib import Path
import re
import sys
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from prepare_profile import fetch

PINS = {
    "iris.jar": (
        "https://cdn.modrinth.com/data/YL57xq9U/versions/zsoi0dso/iris-fabric-1.8.8%2Bmc1.21.1.jar",
        "b5ad39a6cb113ca0a1765f06689f9f4b29ccd0c81247de90b06c42f5da1092f5"),
    "sodium.jar": (
        "https://cdn.modrinth.com/data/AANobbMI/versions/u1OEbNKx/sodium-fabric-0.6.13%2Bmc1.21.1.jar",
        "e04599514d88e41765f710eeba59e3814909833396bc11b977f48fc2e7e50353"),
    "stock": (
        "https://github.com/Beykus-Y/NOISE-Shaders/releases/download/v0.3.0/NOISE-Shaders_v0.3.0.zip",
        "6c4f469d365fc668f8c5cc9254aa932d0633b51a64bde6d554967620cf1d0138"),
    "parent": (
        "https://codeload.github.com/Beykus-Y/NOISE-Shaders/zip/b53b7e5f561e2cec81fbad1f16a198d372cfad99",
        "41dcdea0edb55e17bdfb10e5147c4da850662bee23d6edafaa0387e6ca024658"),
    "fixed": (
        "https://codeload.github.com/Beykus-Y/NOISE-Shaders/zip/802302a11e6618b6f77b52d8a07ba5b034925fa7",
        "3ebb0476f7e43e8cd4b8bdd64b1a39df7d65e15ff8f0cd4935bb15b434fefdd0"),
}
COMMITS = {
    "stock": "a95fee07a5d445d3bc9cd5be6959c5b1d64d8bae",
    "parent": "b53b7e5f561e2cec81fbad1f16a198d372cfad99",
    "fixed": "802302a11e6618b6f77b52d8a07ba5b034925fa7",
}
CASES = (
    "stock-low", "stock-medium", "stock-balanced", "stock-balanced-off",
    "parent-balanced", "fixed-low", "fixed-medium", "fixed-balanced",
)
PACK = "NOISE-under-test.zip"


def prepare(case):
    source, preset, *overrides = case.split("-")
    preset = preset.upper()
    pins = Path("build/pins")
    for mod in ("iris.jar", "sodium.jar"):
        fetch(pins / mod, PINS[mod])
    root = Path("build/inputs") / case
    root.joinpath("config").mkdir(parents=True, exist_ok=True)
    pack = root / "shaderpacks" / PACK
    if source == "stock":
        fetch(pack, PINS[source])
    else:
        snapshot = pins / (source + ".zip")
        fetch(snapshot, PINS[source])
        pack.parent.mkdir(parents=True, exist_ok=True)
        prefix = "NOISE-Shaders-" + COMMITS[source] + "/"
        with ZipFile(snapshot) as incoming, ZipFile(pack, "w", ZIP_DEFLATED) as outgoing:
            for entry in sorted(incoming.namelist()):
                if entry.startswith(prefix + "shaders/") and not entry.endswith("/"):
                    outgoing.writestr(ZipInfo(entry.removeprefix(prefix), (1980, 1, 1, 0, 0, 0)),
                                      incoming.read(entry), ZIP_DEFLATED)
    with ZipFile(pack) as archive:
        options = archive.read("shaders/shaders.properties").decode("utf-8")
    line = next(line for line in options.splitlines() if line.startswith("profile." + preset + "="))
    pairs = line.split("=", 1)[1].split()
    opts = dict(pair.split(":", 1) for pair in pairs)
    if len(opts) != len(pairs) or not all(re.fullmatch(r"[A-Za-z0-9_]+", k) for k in opts):
        raise ValueError("Invalid pinned preset")
    expected = {"LOW": "0", "MEDIUM": "1", "BALANCED": "2"}[preset]
    assert opts["VOXEL_LIGHTING"] == expected
    if overrides:
        opts["VOXEL_LIGHTING"] = "0"
    (pack.parent / (PACK + ".txt")).write_text(
        "".join(f"{key}={value}\n" for key, value in sorted(opts.items())))
    root.joinpath("config/iris.properties").write_text(f"enableShaders=true\nshaderPack={PACK}\n")
    root.joinpath("options.txt").write_text(
        "renderDistance:5\nsimulationDistance:5\nenableVsync:false\n"
        "fullscreen:false\nfov:0.0\nlang:en_us\nsoundCategory_master:0.0\n"
        "pauseOnLostFocus:false\n")
    root.joinpath("requested.properties").write_text(
        f"case={case}\npreset={preset}\ncommit={COMMITS[source]}\nVOXEL_LIGHTING={opts['VOXEL_LIGHTING']}\n"
        f"input_sha256={PINS[source][1]}\npack_sha256={hashlib.sha256(pack.read_bytes()).hexdigest()}\n")


def validate(case, exit_code):
    from PIL import Image, ImageStat

    root = Path("build/profiles") / case
    proof = Path("build/evidence") / case
    outputs = proof.joinpath("client.txt").read_text(errors="replace")
    log = root.joinpath("logs/latest.log").read_text(errors="replace")
    proof.joinpath("latest.log").write_text(log)
    props = Path("build/inputs").joinpath(case, "requested.properties").read_text()
    proof.joinpath("requested.properties").write_text(props)
    combined = outputs + "\n" + log
    receipt = proof.joinpath("result.txt")
    assert re.search(r"TESTLAB_OPENGL=.+llvmpipe", outputs, re.I), "Missing in-client OpenGL/CPU evidence"
    assert re.search(r"TESTLAB_JAVA=21(?:[.+-]|$)", outputs), "Wrong game JVM"
    for mod in ("minecraft:1.21.1", "iris:1.8.8+mc1.21.1", "sodium:0.6.13+mc1.21.1"):
        assert "TESTLAB_MOD=" + mod in outputs, "Wrong mod receipt: " + mod
    if case in {"stock-medium", "stock-balanced", "parent-balanced"}:
        # Only the scoped GLSL compiler result counts; a crash, fallback render or timeout does not.
        assert "TESTLAB_IRIS_FALLBACK_REJECTED" in outputs, "Expected Iris to reject this known broken pipeline"
        assert "TESTLAB_NIGHT_PASS=" not in outputs and not list(root.glob("captures/*.png"))
        assert re.search(r"shadowcomp", combined, re.I) and re.search(r"\bPACKED_TOK\b", combined)
        assert re.search(r"shader compilation failed|failed to compile shader", combined, re.I)
        assert exit_code == 0, "Harness did not close normally after rejecting the expected pipeline"
        receipt.write_text("REPRODUCED shadowcomp GLSL compilation rejection (PACKED_TOK); no fallback image\n")
    else:
        assert exit_code == 0 and "TESTLAB_NIGHT_PASS=" in outputs, "No actual completed night capture"
        assert "TESTLAB_IRIS_FALLBACK_REJECTED" not in outputs
        assert not re.search(r"PACKED_TOK|shader compilation failed|failed to compile shader", combined, re.I)
        assert f"TESTLAB_IRIS_PACK_IN_USE={PACK}" in outputs and "TESTLAB_IRIS_PROFILE=" in outputs
        voxel = re.search(r"^VOXEL_LIGHTING=(\d+)$", props, re.M).group(1)
        assert f"TESTLAB_EFFECTIVE_VOXEL={voxel}" in outputs
        if voxel != "0":
            assert "TESTLAB_IRIS_FEATURES=COMPUTE_SHADERS:true CUSTOM_IMAGES:true" in outputs
        for filename in ("night.png", "night-repeat.png"):
            raw = root / "captures" / filename
            with Image.open(raw) as image:
                assert image.size == (768, 432) and image.format == "PNG"
                assert ImageStat.Stat(image.convert("RGB")).stddev[0] > 4, "Black/uniform placeholder"
            proof.joinpath(filename).write_bytes(raw.read_bytes())
        receipt.write_text(f"PASS actual Iris night frames, effective VOXEL_LIGHTING={voxel}\n")
    print(case, receipt.read_text().strip())


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("case", choices=CASES)
    cli.add_argument("--validate", type=int)
    args = cli.parse_args()
    if args.validate is None:
        prepare(args.case)
    else:
        validate(args.case, args.validate)
