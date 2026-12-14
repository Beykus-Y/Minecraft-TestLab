package io.github.beykusy.testlab;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.client.Minecraft;

/** Staged only for the recording workflow; no wall-clock camera motion or video interpolation. */
public final class Lens {
    private static final int FPS = switch (System.getenv("PLAYBACK_FPS")) {
        case "12" -> 12;
        case "24" -> 24;
        default -> throw new IllegalArgumentException("Expected 12 or 24 fps");
    };
    static final int WIDTH = switch (System.getenv("FRAME_SIZE")) {
        case "960x540" -> 960;
        case "1280x720" -> 1280;
        default -> throw new IllegalArgumentException("Unsupported frame size");
    };
    static final int HEIGHT = WIDTH * 9 / 16;
    private static final int COUNT = 4 * FPS;
    private Lens() {}

    // Stay inside the preloaded camera chunk, crossing the water while tracking the bridge.
    // These are player coordinates. The real eye position is checked and logged separately.
    static ShowcaseLayout.Shot at(ShowcaseLayout.Shot shore, int frame) {
        if (!"shore".equals(shore.id()) || frame < 0 || frame >= COUNT)
            throw new IllegalArgumentException("Expected one bounded shore rail");
        double t = frame / (COUNT - 1.0);
        double u = t * (0.65 + t * (1.05 - 0.70 * t)); // gentle acceleration, no duplicate endpoints
        return new ShowcaseLayout.Shot(shore.id(), shore.description(),
            13.0 + 2.65*u, 65.60 + 2.65*u, 34.50 + 10*u,
            (float)(-69.0 - 44.0*u), (float)(6.0 + 5.0*u),
            shore.time(), shore.storm(), shore.witness(), shore.block());
    }

    // Only touched by the Minecraft client thread; check every render during each readback.
    private static ShowcaseLayout.Shot armed;
    private static int checked;
    public static void rendered(Minecraft client) {
        if (armed == null) return;
        if (!matches(client, armed)) throw new AssertionError("Camera moved during frame readback");
        checked++;
    }

    private static boolean matches(Minecraft c, ShowcaseLayout.Shot target) {
        if (c.player == null || c.level == null || c.gui.screen() != null) return false;
        var cam = c.gameRenderer.mainCamera();
        var p = cam.position();
        return Math.abs(p.x() - target.x()) < .005 && Math.abs(p.z() - target.z()) < .005
            && Math.abs(c.player.getY() - target.y()) < .005
            && Math.abs(p.y() - c.player.getEyeY()) < .005
            && Math.abs(Math.IEEEremainder(cam.yRot() - target.yaw(), 360)) < .01
            && Math.abs(cam.xRot() - target.pitch()) < .01;
    }

    static void record(ClientGameTestContext test, ShowcaseLayout.Shot shore, String variant,
                       Path root, String renderer) throws IOException {
        Path frames = Files.createDirectory(root.resolve("frames"));
        try (var out = Files.newBufferedWriter(root.resolve("timeline.tsv"))) {
            out.write("frame\tseconds\tx\ty\tz\tyaw\tpitch\tworld_time\tweather\tfov\tdistance\twitness\treadback_renders\tiris_start\tiris_end\trenderer\n");
            for (int i = 0; i < COUNT; i++) {
                var target = at(shore, i);
                test.runOnClient(c -> {
                    c.player.snapTo(target.x(), target.y(), target.z(), target.yaw(), target.pitch());
                    c.player.setOldPosAndRot();
                });
                test.waitFor(c -> matches(c,target), 60);
                int start = test.computeOnClient(c -> {
                    ShowcaseCapture.verify(c,target,variant);
                    checked = 0;
                    armed = target;
                    return variant.equals("noise") ? ShowcaseClock.sample().frames() : -1;
                });
                try {
                    test.takeScreenshot(TestScreenshotOptions.of(String.format(Locale.ROOT,"frame-%04d",i))
                        .disableCounterPrefix().withSize(WIDTH,HEIGHT).withDeltaTicks(1).withDestinationDir(frames));
                } finally {
                    test.runOnClient(c -> armed = null);
                }
                var pose = test.computeOnClient(c -> ShowcaseCapture.verify(c,target,variant));
                int renders = test.computeOnClient(c -> checked);
                int end = variant.equals("noise") ? test.computeOnClient(c -> ShowcaseClock.sample().frames()) : -1;
                if (renders < 1 || (start >= 0 && end <= start))
                    throw new AssertionError("Missing world render for frame " + i);
                out.write(String.format(Locale.ROOT,
                    "%d\t%.8f\t%.6f\t%.6f\t%.6f\t%.5f\t%.5f\t%d\t%s\t%.2f\t%d\t%s\t%d\t%d\t%d\t%s%n",
                    i,i/(double)FPS,pose.position().x(),pose.position().y(),pose.position().z(),
                    pose.yaw(),pose.pitch(),pose.time(),pose.weather(),pose.fov(),pose.distance(),
                    pose.sentinel(),renders,start,end,renderer));
                out.flush();
            }
        }
        System.out.printf("TESTLAB_LENS_PASS=%s frames=%d playback=%d native=%dx%d%n",
                          variant,COUNT,FPS,WIDTH,HEIGHT);
    }
}
