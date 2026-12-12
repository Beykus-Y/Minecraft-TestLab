# Native showcase scenes

The `720p showcase research` workflow is separate from the 640×360 technical reference.
It runs Minecraft Java 26.3 through Fabric's real Client GameTest entry point. The left
frame uses the vanilla renderer with the fixture installed, but not Iris or Sodium; it
is not an unaided stock-launcher run. The right frame uses Iris plus Sodium and
the publisher's unmodified NOISE 0.3.0 archive, exactly MEDIUM. Both use the same
Minecraft version, world seed and native 1280×720 capture resolution on Mesa CPU Vulkan.

Scene recipes use natural terrain with authored details made from Minecraft blocks.
They do not require a downloaded world, public world server, player credentials, a GPU,
or the repo owner's PC:

- **Forest**: curving footpath in the seeded coast woodland with irregular trees and layers.
- **Shore**: natural water crossing the centerline and a timber channel bridge.
- **Night**: the forest path lit by the same kinds of recurring warm and cool lanterns on each side.
- **Storm**: an active thunderstorm over the water, with nearby markers and a distant wooded bank.
- **Sunset**: west-facing across open water around evening transition with the bridge in silhouette.
- **Cave**: an authored cavern inside world terrain with a curved passage, rock ribs and alternating lights.
- **Vista**: an elevated camera looking across real coastal terrain to a fixed dry-land target.
- **Village**: a lane with original timber cottages at three depths.

For each scene, the fixture records the actual rendered camera, world clock, weather,
landmark blocks, view settings and active Vulkan device. It waits for the relevant
front-facing chunk samples and the actual light/mesh queues, then freezes world ticks,
runs repeated screenshot-readback warmups at the same frame delta, and captures two
originals. The repeats hold one world and pose; they do not prove independent launches
or bit-exact real-time shader weather. The comparison checks pixel and geometry
provenance and repeat drift. Successful comparison creates **candidates**, not
curated showcase acceptance.

Workflow artifacts preserve unedited PNGs with renderer/fixture diagnostics.
Use the layered receipts and `docs/showcase-review.md` before accepting a scene.
The left and right sides of a comparison are the two literal halves of matching
pixels. Lower-resolution fallback is not enabled automatically.

## Deterministic Iris animation lane

On hosted 26.3 showcase captures only, the fixture supplies Iris 1.12.3 with a
16 ms step per actual rendered frame during warmup and capture. This is a test
clock, not FPS, real-time weather, or evidence of gameplay smoothness. The
world stays frozen as before. The Iris timer and frame counter restart after
the mesh fence for each repeat; animation and accumulation advance through
all 48 readbacks. The NOISE archive and options are unmodified. Inspect
`TESTLAB_IRIS_CLOCK` for pre/post screenshot uniform-supplier observations;
missing hooks, mismatched counts, timing or repeat phases fail the capture.
These are CPU-side Iris uniform sources, not a GPU transfer trace. Reference
captures outside the showcase retain their real clock. No global process clock,
network, or game scheduler is modified.

The [forest/storm canary](https://github.com/Beykus-Y/Minecraft-TestLab/actions/runs/49029074369)
observed matching pre/post frames 144→147 (2.288→2.336 s) on both repeats,
with the original thresholds. This verifies the two camera stations only;
keep the default all-scene run for review. Select `forest,storm` to reproduce
the shorter regression separately.
