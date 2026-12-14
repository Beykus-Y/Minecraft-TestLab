# Lens: a real four-second shore flythrough

After the workflow is on the default branch, open **Actions → Lens shore flythrough → Run workflow**.
Choose vanilla rendering (baseline) or the pinned Iris + NOISE 0.3.0 MEDIUM profile (noise),
a 960×540 or 1280×720 native framebuffer, and 12 or 24 playback frames/s. The same-repo
PR check uses noise / 960×540 / 24. One standard Ubuntu GitHub-hosted runner, no GPU required.

Download **film-…** for the silent H.264 MP4, timeline.tsv and recording.json (7 days).
**frames-…** holds originals and diagnostic logs for 3 days. Verify the SHA-256 receipts
against the original PNGs or movie before sharing. Neither game jars nor worlds are uploaded.
Review actual video for missing terrain, clipping, HUD and flicker; the automatic checks alone
do not establish artistic quality.

The numbered rail uses the existing 26.3 Showcase shore (seed 3481952263, clear skies,
9900 ticks, 70° FOV, 12 chunks, first person spectator). It rises and crosses the channel
toward the bridge, from player position (13, 65.60, 34.50), yaw/pitch −69°/6°,
to (15.65, 68.25, 44.50), −113°/11°. The TSV records the camera at eye height.
Pose and weather are verified, the in-frame landmark must remain present, and every
readback must observe world rendering at the requested pose. A sequence with missing
or duplicate frames, a stalled camera or a mismatched decoded stream fails closed.

This is an offline camera tool, **not an FPS benchmark or a live screen recording**.
World ticks freeze after preparation; Iris time advances by 16 ms per *internal* render.
Internal renders per readback can differ from playback cadence; inspect iris_start/end.
The rail follows frame indices independent of wall time; bit-identical temporal shader
effects are not guaranteed. FFmpeg uses the raw sequence without interpolation or resizing.

Only this workflow stages lens.patch and Lens.java into the disposable runner checkout.
It reuses the established warm-up, world, render counter and active shader checks.
Default screenshot sources, artifacts and workflows are unchanged. If those hooks
change, the patch must still pass git apply --check and be reviewed against upstream.
