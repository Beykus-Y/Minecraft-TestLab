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
    static final int WIDTH = 1080, HEIGHT = 1920;
    private static final int COUNT = 7 * FPS;
    private Lens() {}

    // Each camera remains inside its original fully loaded chunk.
    static ShowcaseLayout.Shot at(ShowcaseLayout.Shot shot, int frame) {
        double t = frame / (COUNT - 1.0);
        double u = t * (0.65 + t * (1.05 - 0.70 * t));
        return switch (shot.id()) {
            case "cave" -> new ShowcaseLayout.Shot(shot.id(), shot.description(),
                14.2 - 11.6*u, -20.12 + 2.45*u, 6.35 + 4.65*u,
                (float)(84 + 12*u), (float)(-8 + 14*u),
                shot.time(), shot.storm(), shot.witness(), shot.block());
            case "sunset" -> new ShowcaseLayout.Shot(shot.id(), shot.description(),
                14.7 - 12.35*u, 65.15 + 10.1*u, 11.8 - 6*u,
                (float)(102 - 21*u), (float)(-4 + 19*u),
                shot.time(), shot.storm(), shot.witness(), shot.block());
            default -> throw new IllegalArgumentException(shot.id());
        };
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

    static void scout(ClientGameTestContext test, ShowcaseLayout.Shot scene,String variant,Path root) throws IOException {
        var folder=Files.createDirectories(root.resolve("scouts"));
        for(int frame:new int[]{0,COUNT/2,COUNT-1,0}) {
            var target=at(scene,frame);
            test.runOnClient(c -> {
                c.player.snapTo(target.x(),target.y(),target.z(),target.yaw(),target.pitch());
                c.player.setOldPosAndRot();
            });
            test.waitFor(c -> matches(c,target),60);
            if(scene.id().equals("sunset")) test.runOnClient(c -> {
                var summit=new net.minecraft.core.BlockPos(15-157,90,8-28);
                if(c.level.getBlockState(summit).isAir()) throw new AssertionError("Missing ridge");
            });
            var opt=TestScreenshotOptions.of(scene.id()+"-"+frame).disableCounterPrefix()
                .withSize(WIDTH,HEIGHT).withDeltaTicks(1).withDestinationDir(folder);
            for(int i=0;i<5;i++) test.takeScreenshot(opt);
            test.computeOnClient(c -> ShowcaseCapture.verify(c,target,variant));
        }
        Files.writeString(folder.resolve(scene.id()+".ready"),"Camera views only; not final temporal history.\n");
    }

    static void record(ClientGameTestContext test, ShowcaseLayout.Shot shore, String variant,
                       Path root, String renderer) throws IOException {
        root = Files.createDirectory(root.resolve(shore.id()));
        Path frames = Files.createDirectory(root.resolve("frames"));
        try (var out = Files.newBufferedWriter(root.resolve("timeline.tsv"))) {
            out.write("frame\tseconds\tx\ty\tz\tyaw\tpitch\tworld_time\tweather\tfov\tdistance\twitness\treadback_renders\tiris_start\tiris_end\trenderer\n");
            for (int i = 0; i < 144; i++) {
                var target = at(shore, i);
                test.runOnClient(c -> {
                    c.player.snapTo(target.x(), target.y(), target.z(), target.yaw(), target.pitch());
                    c.player.setOldPosAndRot();
                });
                test.waitFor(c -> matches(c,target), 60);
                int start = test.computeOnClient(c -> {
                    ShowcaseCapture.verify(c,target,variant);
                    checked = 0;
                    int phase = variant.equals("noise") ? ShowcaseClock.sample().frames() : -1;
                    armed = target;
                    return phase;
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
                          variant,144,FPS,WIDTH,HEIGHT);
    }
}
