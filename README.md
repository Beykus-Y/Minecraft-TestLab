# Minecraft TestLab

Reproducible Minecraft Java client experiments on standard GitHub-hosted runners.
The first vertical slice captures the same procedural fixtures with the Vanilla
renderer and with NOISE Shaders 0.3.0, using Mesa LLVMpipe and Xvfb on Ubuntu.
The SDL X11 entry point uses EGL for OpenGL context creation. A positive
`glxinfo` alone is not a game-window check: the earlier GLX route exposed
llvmpipe but failed when the game requested a matching SDL visual.
The documented software Vulkan alternative (Mesa lavapipe) is a separate
experiment; passing a driver probe does not establish a rendered game frame.
The left profile still uses Fabric for the test fixture, but has no Iris, Sodium
or shaderpack; this is not yet a standalone Mojang Launcher Vanilla test.

Download `noise-0.3.0-matched-gallery` from a successful Actions run, extract it
and open `index.html`. Originals are byte-preserved. The split uses the left
half of the Vanilla renderer frame and the right half of the NOISE frame at 1:1
resolution. No generative imagery is used. Absolute RGB differences are
diagnostic, not an automatic visual quality verdict. Raw diagnostic artifacts
remain available on a failed or partial capture. The untrusted PR workflow
does not receive secrets or upload Minecraft game binaries.

## Pinned reference

- Minecraft 26.3 and Java 25; official binaries obtained on demand by Fabric Loom.
- Fabric Loader 0.20.1, Fabric API 0.169.0+26.3, Loom 1.19.7, Gradle 9.8.0.
- Iris 1.12.3 for Minecraft 26.3 and Sodium 0.9.4 for Minecraft 26.3;
  official Modrinth distribution, both checked against committed SHA-256 pins.
- [NOISE 0.3.0](https://github.com/Beykus-Y/NOISE-Shaders/releases/tag/v0.3.0),
  commit `a95fee07a5d445d3bc9cd5be6959c5b1d64d8bae`. Fetch the attached ZIP,
  not a source archive, and verify its publisher SHA-256 before use.
- The pull request smoke renders Plains first. Workflow dispatch also lets you
  run all five separate seed-1 debug fixtures below.
  Numerically matched camera, day time, weather requested, FOV, draw distance
  and output resolution. Water, terrain, foliage and lighting are real game
  rendering. Weather particles and shader wall-clock animation may vary.
- Configurable named presets use values read from the pinned shaderpack ZIP;
  the workflow defaults to MEDIUM. This records a requested preset, not a
  guarantee that every optional effect is active or correct.

| Fixture | Camera focus |
| --- | --- |
| Plains | Open sky, grass, rocks and simple distant trees |
| Forest | Programmatically placed oak canopy |
| Shore | Water, sand, shoreline and sunset |
| Night | Warm/cool block lighting and stone walls |
| Storm | Rain, water and a wooden structure |

## Separation and evidence

`renderScenes` is a backend adapter (Loom ClientProductionRunTask), `SceneCapture`
owns world state/input/frame capture, `prepare_profile.py` owns the pinned
profiles, and `compare_frames.py` verifies and renders evidence only.
The fixture uses the Fabric Client GameTest entry point; no external launcher
auth changes, borrowed account tokens, session emulation, or multiplayer login.
This follows the validated patterns in [FolioSeek #13](https://github.com/Beykus-Y/FolioSeek/pull/13)
and the [Hopperwright](https://github.com/Beykus-Y/Hopperwright),
[MapWallProof](https://github.com/Beykus-Y/MapWallProof) and
[PackOrigin](https://github.com/Beykus-Y/PackOrigin) production client/server CI.

An active in-game Mesa renderer and affirmative Iris pack-use proof are
required. PNG presence and a zero exit status alone are insufficient.
Neither LLVMpipe software timing nor these fixtures predict GPU performance.
Minecraft jars, dependencies, and shaderpack ZIPs are never released or
uploaded in this project. They remain subject to their own terms.

Untested: stock no-Fabric launcher, OptiFine, authenticated online
multiplayer, GPU parity, older releases, other shaders, and dedicated-server
profiles for this repository. Add independently proven adapters and scenes
rather than interpreting an enumerated matrix as support.
