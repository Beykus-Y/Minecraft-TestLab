# Minecraft 1.21.1 Iris/OpenGL reproduction

This narrowly scoped adapter runs the real Minecraft 1.21.1 client via Fabric Loom's production-client test task under Xvfb/Mesa llvmpipe. It does not change the main 26.3 harness. Official Minecraft and dependency binaries are resolved on the runner; no game, save, token, or pack is committed or included in artifacts. A disposable integrated single-player fixture uses generated blocks, not player accounts or multiplayer. No launcher authentication or EULA gate is modified.

Pinned Iris 1.8.8 and Sodium 0.6.13 for Fabric 1.21.1; Java 21. Compare release 0.3.0 with exact PR #4 source (`802302a1`) for LOW, MEDIUM and BALANCED. Include stock BALANCED with only voxel lighting disabled. Every successful case must prove active Iris pipeline, effective profile, actual OpenGL driver, and a captured matching night frame; stock failures must reach and identify `shadowcomp` without presenting a fallback frame.

This branch does not authorize or certify a NOISE release or claim parity with every Iris patch, OptiFine or physical GPU.
