#!/usr/bin/env python3
"""Stage and verify an isolated f5b25478 AO2 diagnostic. Never modifies the shader checkout."""
import argparse
import hashlib
import json
from pathlib import Path
import statistics
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from prepare_profile import PACK, PINS, fetch

PIN = "f5b25478af5d6171ca38684fe1da252134e35490"
SCENE = "gtao-sand-step"
JAVA = Path("src/main/java/io/github/beykusy/testlab")
ROOT = Path("build/profile-input/noise")
DIAG = Path("build/showcase-diagnostics")
CAPTURES = Path("build/profiles/noise/captures-showcase")
LAYOUT = """
    private static Shot gtaoSandStep(ServerLevel level) {
        // Camera looks along +Z and slightly +X, approaching z=0 from the upper sand surface.
        // Cut the right-angle lip without changing material; keep broad coplanar sand on
        // both sides so it supplies its own reference. The three-high facing wall on the
        // lower right makes a genuine concave contact control in the same frame.
        for (int x=-11; x<=11; x++) for (int z=-10; z<=12; z++) {
            for (int y=98; y<=106; y++)
                set(level,new BlockPos(x,y,z),Blocks.AIR);
            int top=z<0?100:99;
            for (int y=98; y<top; y++) set(level,new BlockPos(x,y,z),Blocks.SANDSTONE);
            set(level,new BlockPos(x,top,z),Blocks.SAND);
        }
        for (int x=3; x<=6; x++) for (int z=3; z<=4; z++)
            for (int y=100; y<=102; y++) set(level,new BlockPos(x,y,z),Blocks.SAND);
        BlockPos upper=new BlockPos(-1,100,-1), lower=new BlockPos(-1,99,0);
        if (!level.getBlockState(upper).is(Blocks.SAND)
            || !level.getBlockState(lower).is(Blocks.SAND)
            || !level.getBlockState(lower.above()).isAir()
            || !level.getBlockState(new BlockPos(3,102,3)).is(Blocks.SAND))
            throw new AssertionError("The sand step or concave control is missing");
        return new Shot("gtao-sand-step",
            "A sunlit sand plane with a one-block convex lip and a lower-right concave wall contact",
            -0.75,101.80,-2.55,-14.0f,42.0f,6000,false,upper,Blocks.SAND);
    }
"""


def git(source, *args):
    return subprocess.check_output(["git", "-C", str(source), *args], text=True).strip()


def replace_once(data, a, b):
    if data.count(a) != 1:
        raise ValueError(f"Expected one exact staging anchor for {a!r}")
    return data.replace(a, b, 1)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def stage(source, arm):
    assert git(source, "rev-parse", "HEAD") == PIN
    assert not git(source, "status", "--porcelain")
    DIAG.mkdir(parents=True, exist_ok=True)
    (ROOT / "config").mkdir(parents=True, exist_ok=True)
    (ROOT / "shaderpacks").mkdir(parents=True, exist_ok=True)
    for name in ("iris.jar", "sodium.jar"):
        fetch(Path("build/pins") / name, PINS[name])
    # Match the published TestLab defaults; ShowcaseCapture owns fixed FOV, draw distance and framebuffer.
    (ROOT / "options.txt").write_text(
        "preferredGraphicsBackend:opengl\nrenderDistance:5\nsimulationDistance:5\nenableVsync:false\n"
        "fullscreen:false\nfov:0.0\nlang:en_us\nsoundCategory_master:0.0\n", encoding="utf-8"
    )
    props = "shaders/shaders.properties"
    options = "shaders/lib/noise_options.glsl"
    gtao = "shaders/lib/noise_gtao.glsl"
    raw = (source / props).read_bytes().decode("utf-8")
    medium, = [line for line in raw.splitlines() if line.startswith("profile.MEDIUM=")]
    settings = dict(x.split(":", 1) for x in medium.split("=", 1)[1].split())
    assert settings["AO"] == "1" and settings["RENDER_SCALE"] == "0.85"
    assert settings["UPSCALE_MODE"] == "1" and "DEBUG_VIEW" not in settings
    debug = replace_once(medium, " AO:1 ", " AO:2 ") + " DEBUG_VIEW:16"
    overlays = {props: replace_once(raw, medium, debug).encode("utf-8")}
    assert "#define DEBUG_VIEW 0 " in (source / options).read_text(encoding="utf-8")
    if arm == "constant":
        data = (source / gtao).read_bytes()
        overlays[gtao] = replace_once(
            data, b"int frameIndex\n) {\n\t#if AO < 2",
            b"int frameIndex\n) {\n\t// QA-only sentinel: no horizon or depth influence.\n"
            b"\treturn logicalUv.x < 0.5 ? 0.25 : 0.75;\n\t#if AO < 2",
        )
    paths = git(source, "ls-tree", "-r", "--name-only", "HEAD", "--", "shaders").splitlines()
    assert len(paths) >= 60 and {props, options, gtao} <= set(paths)
    name = f"NOISE-gtao-{arm}-{PIN[:12]}.zip"
    pack = ROOT / "shaderpacks" / name
    with ZipFile(pack, "w", compression=ZIP_DEFLATED) as archive:
        for path in sorted(paths):
            file = source / path
            assert file.is_file() and not file.is_symlink()
            entry = ZipInfo(path)
            archive.writestr(entry, overlays[path] if path in overlays else file.read_bytes(),
                             compress_type=ZIP_DEFLATED)
    digest = sha(pack.read_bytes())
    (ROOT / "config/iris.properties").write_text(f"enableShaders=true\nshaderPack={name}\n", encoding="utf-8")
    settings.update(AO="2", DEBUG_VIEW="16")
    config = "".join(f"{key}={value}\n" for key, value in sorted(settings.items()))
    pack.with_suffix(".zip.txt").write_text(config, encoding="utf-8")
    (DIAG / "requested-preset.txt").write_text("MEDIUM with explicit AO=2 and DEBUG_VIEW=16\n" + config, encoding="utf-8")
    stage_capture = {
        Path("build.gradle"): [(PACK, name)],
        JAVA / "ShowcaseCapture.java": [(PACK, name), (PINS[PACK][1], digest)],
        JAVA / "ShowcaseLayout.java": [
            ('"vista", "village");', '"vista", "village", "' + SCENE + '");'),
            ('case "forest" -> forest(level);', 'case "forest" -> forest(level);\n            case "' + SCENE + '" -> gtaoSandStep(level);'),
            ("    private static Shot forest", LAYOUT + "\n    private static Shot forest"),
        ],
    }
    for path, replacements in stage_capture.items():
        data = path.read_text(encoding="utf-8")
        for a, b in replacements:
            data = replace_once(data, a, b)
        path.write_text(data, encoding="utf-8")
    receipt = dict(commit=PIN, shader_tree=git(source, "rev-parse", "HEAD:shaders"),
                   testlab_commit=git(Path("."), "rev-parse", "HEAD"), arm=arm, pack=name, sha256=digest,
                   base_preset="MEDIUM", overrides=dict(AO=2, DEBUG_VIEW=16), render_scale=0.85,
                   diagnostic="post-history, bilateral debug16; no pre-temporal readback",
                   overlay_sha256={k: sha(v) for k,v in overlays.items()},
                   original_ao_sha256=sha((source / gtao).read_bytes()), scene=SCENE)
    (DIAG / "pack.json").write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")


def verify(arm):
    from PIL import Image
    samples = []
    for repeat in (1, 2):
        file = CAPTURES / f"{SCENE}-r{repeat}.png"
        with Image.open(file) as img:
            assert img.format == "PNG" and img.size == (1280, 720)
            gray = img.convert("L")
            # Away from the join and the contact wall: two foreground sand patches.
            left = statistics.median(gray.crop((270, 512, 470, 638)).getdata())
            right = statistics.median(gray.crop((810, 512, 1010, 638)).getdata())
            samples.append(dict(repeat=repeat, left=left, right=right, sha256=sha(file.read_bytes())))
    (DIAG / "samples.json").write_text(json.dumps(samples, indent=2) + "\n", encoding="utf-8")
    if arm == "constant":
        assert all(r["right"] - r["left"] >= 65 for r in samples), "Expected strong 0.25/0.75 post-history sentinel split"
    print(json.dumps(samples, indent=2))


if __name__ == "__main__":
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("action", choices=("stage", "verify"))
    args.add_argument("arm", choices=("baseline", "constant"))
    args.add_argument("source", type=Path, nargs="?", default=Path(".qa/noise-source"))
    opts = args.parse_args()
    if opts.action == "stage":
        stage(opts.source, opts.arm)
    else:
        verify(opts.arm)
