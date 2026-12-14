#!/usr/bin/env python3
"""Reproduce the exact NOISE cave-air comparison with unmodified live auto-exposure."""
import argparse
import hashlib
import json
from pathlib import Path
import statistics
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from tools.prepare_profile import PACK, PINS, fetch

PINS_NOISE = {
    "baseline": "f5b25478af5d6171ca38684fe1da252134e35490",
    "candidate": "53d6f32fa351dfe3681b1f83415a0287f9f67d6c",
}
SCENE = "cave-mouth"
SCENES = ("cave", "storm", SCENE)
EXPOSURE_BLOB = "4690119c24240a944798c81f832f00cea1281e9a"
JAVA = Path("src/main/java/io/github/beykusy/testlab")
ROOT = Path("build/profile-input/noise")
DIAG = Path("build/showcase-diagnostics")
CAPTURES = Path("build/profiles/noise/captures-showcase")
LAYOUT = """
    private static Shot caveMouth(ServerLevel level) {
        // Near-surface roof meets a genuinely open strip, defined by this world's
        // live heightmap, not by an assumption that all overburden ends below 70.
        final int x0=111, z0=92;
        for (int x=-6; x<=6; x++) for (int z=-8; z<=32; z++) {
            boolean wall=Math.abs(x)>=5 || z==-8;
            boolean covered=z<=11;
            int ceiling=Math.max(65,height(level,Heightmap.Types.WORLD_SURFACE,x0+x,z0+z))+1;
            for (int y=51; y<=ceiling; y++) {
                Block block;
                if (y<=52) {
                    block=(x*7+z*13)%5==0?Blocks.TUFF:Blocks.COBBLED_DEEPSLATE;
                } else if (wall && y<=61) {
                    block=y<57?Blocks.DEEPSLATE:Blocks.STONE;
                } else if (covered && y>=58) {
                    if (y>60) continue;
                    block=Blocks.STONE;
                } else {
                    block=Blocks.AIR;
                }
                set(level, new BlockPos(x0+x,y,z0+z),block);
            }
        }
        set(level,new BlockPos(x0-4,54,z0+4),Blocks.SHROOMLIGHT);
        set(level,new BlockPos(x0+4,54,z0+7),Blocks.SEA_LANTERN);
        set(level,new BlockPos(x0-4,54,z0+13),Blocks.SHROOMLIGHT);
        var witness=new BlockPos(x0,52,z0+21);
        set(level,witness,Blocks.CALCITE);
        return new Shot("cave-mouth","Roof at Y58, near-surface camera at eye Y55, warm and cyan "
            +"lamps, and a genuinely exposed ravine strip",x0+.5,53.35,z0+.5,1.0f,2.0f,6500,false,witness,Blocks.CALCITE);
    }
"""

LIGHT_WITNESS = """
        if (shot.id().equals("cave-mouth")) {
            var eye=new net.minecraft.core.BlockPos((int)Math.floor(pos.x()),(int)Math.floor(pos.y()),(int)Math.floor(pos.z()));
            var strip=new net.minecraft.core.BlockPos(111,55,113);
            var kind=net.minecraft.world.level.LightLayer.SKY;
            int eyeSky=client.level.getBrightness(kind,eye), stripSky=client.level.getBrightness(kind,strip);
            require(pos.y()<62 && eyeSky<=8 && stripSky==15 && client.level.getFluidState(eye).isEmpty(),
                "Cave-mouth lighting control not established: eyeY="+pos.y()+" eyeSky="+eyeSky+" stripSky="+stripSky);
            System.out.printf(Locale.ROOT,"TESTLAB_CAVE_MOUTH_LIGHT=eyeY=%.2f eyeSky=%d stripSky=%d%n",
                pos.y(),eyeSky,stripSky);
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
    pin = PINS_NOISE[arm]
    assert git(source, "rev-parse", "HEAD") == pin
    assert git(source, "rev-parse", "HEAD:shaders/program/composite.vsh") == EXPOSURE_BLOB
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
    original = (source / props).read_bytes().decode("utf-8")
    medium, = [line for line in original.splitlines() if line.startswith("profile.MEDIUM=")]
    settings = dict(x.split(":", 1) for x in medium.split("=", 1)[1].split())
    assert settings["RENDER_SCALE"] == "0.85" and settings["UPSCALE_MODE"] == "1"
    assert settings["EYE_ADAPTATION"] == "1" and settings["VOXEL_VOLUMETRICS"] == "1"
    assert "DEBUG_VIEW" not in settings
    paths = git(source, "ls-tree", "-r", "--name-only", "HEAD", "--", "shaders").splitlines()
    assert len(paths) >= 60 and {props, "shaders/program/composite.vsh", "shaders/lib/noise_volumetrics.glsl"} <= set(paths)
    name = f"NOISE-cave-air-{arm}-{pin[:12]}.zip"
    pack = ROOT / "shaderpacks" / name
    with ZipFile(pack, "w", compression=ZIP_DEFLATED) as archive:
        for path in sorted(paths):
            file = source / path
            assert file.is_file() and not file.is_symlink()
            entry = ZipInfo(path)
            archive.writestr(entry, file.read_bytes(),
                             compress_type=ZIP_DEFLATED)
    digest = sha(pack.read_bytes())
    (ROOT / "config/iris.properties").write_text(f"enableShaders=true\nshaderPack={name}\n", encoding="utf-8")
    config = "".join(f"{key}={value}\n" for key, value in sorted(settings.items()))
    pack.with_suffix(".zip.txt").write_text(config, encoding="utf-8")
    (DIAG / "requested-preset.txt").write_text("Official stock MEDIUM, native eye adaptation enabled\n" + config, encoding="utf-8")
    stage_capture = {
        Path("build.gradle"): [(PACK, name)],
        JAVA / "ShowcaseCapture.java": [
            (PACK, name), (PINS[PACK][1], digest),
            ("        verifyShader(variant);", LIGHT_WITNESS + "\n        verifyShader(variant);"),
        ],
        JAVA / "ShowcaseLayout.java": [
            ('"vista", "village");', '"vista", "village", "' + SCENE + '");'),
            ('case "forest" -> forest(level);', 'case "forest" -> forest(level);\n            case "' + SCENE + '" -> caveMouth(level);'),
            ("    private static Shot forest", LAYOUT + "\n    private static Shot forest"),
        ],
    }
    for path, replacements in stage_capture.items():
        data = path.read_text(encoding="utf-8")
        for a, b in replacements:
            data = replace_once(data, a, b)
        path.write_text(data, encoding="utf-8")
    receipt = dict(commit=pin, shader_tree=git(source, "rev-parse", "HEAD:shaders"),
                   testlab_commit=git(Path("."), "rev-parse", "HEAD"), arm=arm, pack=name, sha256=digest,
                   preset="MEDIUM", render_scale=0.85, auto_exposure="native, stock EYE_ADAPTATION=1",
                   game_clock="same fenced advance as native TestLab showcase",
                   composite_vsh_blob=EXPOSURE_BLOB, overlays={}, scenes=SCENES)

    (DIAG / "pack.json").write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")


def verify(arm):
    from PIL import Image
    samples = []
    for scene in SCENES:
        for repeat in (1, 2):
            file = CAPTURES / f"{scene}-r{repeat}.png"
            with Image.open(file) as img:
                assert img.format == "PNG" and img.size == (1280, 720)
                gray = img.convert("L")
                extrema = gray.getextrema()
                assert extrema[1] - extrema[0] >= 16, f"No usable image signal: {file}"
                samples.append(dict(scene=scene, repeat=repeat, gray_range=extrema,
                                    median=statistics.median(gray.getdata()), sha256=sha(file.read_bytes())))
    (DIAG / "samples.json").write_text(json.dumps(samples, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(samples, indent=2))


if __name__ == "__main__":
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("action", choices=("stage", "verify"))
    args.add_argument("arm", choices=("baseline", "candidate"))
    args.add_argument("source", type=Path, nargs="?", default=Path(".qa/noise-source"))
    opts = args.parse_args()
    if opts.action == "stage":
        stage(opts.source, opts.arm)
    else:
        verify(opts.arm)
