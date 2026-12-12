# NOISE 0.3.0: six stock profile canaries

[First matrix run](https://github.com/Beykus-Y/Minecraft-TestLab/actions/runs/49028975832) · [exact source](https://github.com/Beykus-Y/Minecraft-TestLab/commit/3693f65d1260359ff788bbf1f5903f4fed41dbf1) · [workflow](../.github/workflows/noise-preset-canaries.yml).
These are test criteria, **not results**. A canary does not certify the eight-scene showcase or other drivers. No GPU performance claims.

One Fabric-hosted Vanilla renderer baseline without Iris/Sodium and six isolated
Iris 1.12.3 + Sodium 0.9.4 clients on Minecraft 26.3, Vulkan Mesa CPU, Java 25.
The shared baseline is from this run only. Capture shore and cave twice per profile, 1280×720 output.
A missing or mismatched baseline blocks visual comparison, not diagnosis of individual launches.

## What to expect

Source: [stock release](https://github.com/Beykus-Y/NOISE-Shaders/releases/tag/v0.3.0),
`NOISE-Shaders_v0.3.0.zip` SHA-256 `6c4f469d365fc668f8c5cc9254aa932d0633b51a64bde6d554967620cf1d0138`.
The table lists the 29 varying options of 41 per profile in `shaders/shaders.properties`.
Full requested settings are in each shader job's `showcase-diagnostics/requested-preset.txt`.
These are configuration values, not measurements of rendered effects.

| Option | POTATO | LOW | MEDIUM | BALANCED | HIGH | ULTRA |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `shadowMapResolution` | 1024 | 1024 | 1536 | 2048 | 3072 | 4096 |
| `shadowDistance` | 64.0 | 96.0 | 96.0 | 128.0 | 160.0 | 192.0 |
| `entityShadowDistanceMul` | 0.25 | 0.25 | 0.50 | 0.50 | 1.00 | 1.00 |
| `SHADOW_SAMPLES` | 0 | 4 | 8 | 12 | 16 | 32 |
| `SHADOW_SOFTNESS` | 0.65 | 0.65 | 1.00 | 1.00 | 1.00 | 1.35 |
| `FOG_QUALITY` | 0 | 1 | 1 | 2 | 2 | 2 |
| `REFLECTIONS` | 0 | 0 | 1 | 1 | 2 | 2 |
| `VOLUMETRICS` | 0 | 1 | 2 | 2 | 3 | 4 |
| `VOXEL_VOLUMETRICS` | 0 | 0 | 1 | 1 | 1 | 1 |
| `VOLUMETRIC_TEMPORAL` | 0 | 0 | 1 | 1 | 1 | 1 |
| `CLOUD_QUALITY` | 1 | 1 | 2 | 2 | 3 | 3 |
| `CLOUD_RESOLUTION` | 0 | 0 | 0 | 0 | 0 | 1 |
| `AO` | 0 | 0 | 1 | 2 | 2 | 2 |
| `CONTACT_SHADOWS` | 0 | 0 | 1 | 1 | 1 | 1 |
| `SSGI` | 0 | 0 | 1 | 2 | 2 | 3 |
| `VOXEL_LIGHTING` | 0 | 0 | 1 | 2 | 2 | 3 |
| `HAND_LIGHT` | 1 | 1 | 2 | 2 | 2 | 2 |
| `HAND_LIGHT_RANGE` | 10.0 | 12.0 | 12.0 | 12.0 | 15.0 | 15.0 |
| `BLOOM` | 0 | 0 | 1 | 1 | 1 | 1 |
| `BLOOM_RESOLUTION` | 0 | 0 | 0 | 0 | 0 | 1 |
| `WAVES` | 0 | 1 | 1 | 1 | 1 | 1 |
| `WIND` | 0 | 1 | 1 | 1 | 1 | 1 |
| `EMISSIVE_MATERIALS` | 0 | 1 | 1 | 1 | 1 | 1 |
| `EYE_ADAPTATION` | 0 | 1 | 1 | 1 | 1 | 1 |
| `AA_MODE` | 1 | 1 | 2 | 2 | 2 | 2 |
| `TEMPORAL_FRAMES` | 1 | 1 | 4 | 8 | 10 | 12 |
| `UPSCALE_MODE` | 1 | 1 | 1 | 0 | 0 | 0 |
| `RENDER_SCALE` | 0.50 | 0.67 | 0.85 | 1.00 | 1.00 | 1.00 |
| `UPSCALE_QUALITY` | 0 | 0 | 0 | 0 | 0 | 1 |

**Output size is not internal shading resolution.** With both Iris features defined,
`shaders/lib/noise_render_scale.glsl:10–22` selects a scaled viewport for passes using
that helper when `UPSCALE_MODE=1`. At 1280×720, the expected floored sizes are
640×360, 857×482 and 1088×612 respectively for POTATO, LOW and MEDIUM.
BALANCED, HIGH and ULTRA use 1.0. Without those features the helper selects 1.0.
These are derived expectations, not measured per-pass buffer dimensions.
The harness preserves the game's PNGs and never upscales them itself.

## Evidence contract

1. Download `raw-baseline` and `raw-<PROFILE>` from the **same run**. Verify artifact digests
   against GitHub and both `showcase-diagnostics/source-commit.txt` values against the run SHA.
   Check `client.txt`, `vulkaninfo.txt` and the game log for the active render device,
   shader compiler errors, fallback and rejected scenes. Keep failures isolated per profile.
2. Require the exact stock pack name, API in-use state, Iris fallback false and the observed
   `TESTLAB_ACTIVE_IRIS=Profile: <PROFILE> (+0 options changed by user) fallback=false`
   marker on the capture path. Inspect both optional flags, `COMPUTE_SHADERS` and `CUSTOM_IMAGES`.
   They are not effects. Zero reflections, bloom, voxel lighting and SSGI are intentional on
   POTATO and LOW. Distinguish an optional feature path from Iris replacing the pack.
3. Require both pass markers and the matching `canary-<PROFILE>` evidence job. The unchanged
   [comparator](../tools/compare_showcase.py) checks dimensions, source, preset, camera,
   weather, time, seed, landmark, graphics and repeat stability. `--canary` permits a
   two-scene selection; it does not lower stability thresholds. Keep both originals per
   renderer per scene. No substitution from another preset, rerun or capture branch.
4. Open both repeats and the native splits. Shore: inspect far-bank continuity under the
   arch, water surface, bed and seagrass, bridge piles and lamp reflections. Cave:
   inspect near and far warm/cool lamps, stone detail, haze and lost shadow contrast.
   Reject loading holes or camera drift even when repeats pass. A still cannot prove
   temporal stability during motion, nor isolate a single option across two presets.
5. Record each profile separately: infrastructure failure, compiler failure (quote the first
   relevant diagnostic), fallback/profile mismatch, rendered but unreliable comparison,
   matched canary pending human review, or visually reviewed with observed limitations.
   A green job alone is never a visual verdict.
