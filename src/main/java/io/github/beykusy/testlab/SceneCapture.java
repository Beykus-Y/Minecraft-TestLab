package io.github.beykusy.testlab;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import org.lwjgl.opengl.GL11;

public final class SceneCapture implements FabricClientGameTest {
    static final AtomicLong RENDERED_FRAMES = new AtomicLong();
    private static final String PACK = "NOISE-Shaders_v0.3.0.zip";
    private static final int WIDTH = 640, HEIGHT = 360, FOV = 70, DISTANCE = 5;
    private static final List<Scene> SCENES = List.of(
        new Scene("plains", 0.5, 6, 9.5, -12, 12, 3000, "clear"),
        new Scene("forest", 0.5, 3, 5.5, 0, 3, 4500, "clear"),
        new Scene("shore", 4.5, 4, 6.5, 18, 12, 11600, "clear"),
        new Scene("night", 0.5, 3, 6.5, 0, 7, 17000, "clear"),
        new Scene("storm", -3.5, 4, 6.5, -20, 7, 6500, "thunder")
    );
    private record Scene(String id, double x, double y, double z, int yaw,
                         int pitch, int time, String weather) { }

    @Override public void runTest(ClientGameTestContext test) {
        try { runCapture(test); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    private void runCapture(ClientGameTestContext test) throws java.io.IOException {
        String variant = System.getProperty("testlab.variant");
        String selection = System.getProperty("testlab.scenes", "all");
        int warm = Integer.getInteger("testlab.warmframes", 24);
        require(warm >= 12 && warm <= 180, "warm frame count must be 12..180");
        var selected = SCENES.stream().filter(s -> selection.equals("all") || s.id.equals(selection)).toList();
        require(!selected.isEmpty(), "Unknown scene: " + selection);
        Path output = FabricLoader.getInstance().getGameDir().resolve("captures");
        Files.createDirectories(output);
        test.getInput().resizeWindow(WIDTH, HEIGHT);
        test.runOnClient(client -> {
            client.options.renderDistance().set(DISTANCE);
            client.options.fov().set(FOV);
            client.options.hideGui = true;
        });

        String graphics = test.computeOnClient(client -> {
            String glRenderer = GL11.glGetString(GL11.GL_RENDERER);
            require(glRenderer != null && glRenderer.toLowerCase(Locale.ROOT).contains("llvmpipe"),
                "Expected active OpenGL LLVMpipe, got " + glRenderer);
            String api = GL11.glGetString(GL11.GL_VERSION);
            require(api != null, "OpenGL version missing");
            var capabilities = org.lwjgl.opengl.GL.getCapabilities();
            System.out.printf(Locale.ROOT, "TESTLAB_RENDERER=OpenGL %s / %s compute=%s image_load_store=%s%n",
                api, glRenderer, capabilities.OpenGL43, capabilities.OpenGL42);
            return glRenderer;
        });
        StringBuilder manifest = new StringBuilder("scene\tx\ty\tz\tyaw\tpitch\ttime\tweather\tfov\tdistance\twarmframes\trenderer\tvariant\n");

        for (Scene scene : selected) {
            try (var world = test.worldBuilder().setUseConsistentSettings(true).create()) {
                world.getConnection().waitForChunksRender();
                world.getServer().runOnServer(server -> setup(server, scene));
                test.waitTicks(4);
                world.getConnection().waitForChunksRender();
                test.waitFor(client -> client.player != null && client.gui.screen() == null
                    && near(client.player.getX(), scene.x) && near(client.player.getY(), scene.y)
                    && near(client.player.getZ(), scene.z), 300);
                // TestInput offers a supported exact camera operation instead of
                // introducing external desktop input/replay timing dependencies.
                test.getInput().lookAt(scene.yaw, scene.pitch);
                long before = RENDERED_FRAMES.get();
                // Client GameTest can throttle passive rendering. Each explicit
                // warm capture renders through Minecraft GameRenderer, submits and
                // completes GPU readback, not merely a simulation tick.
                var warmup = TestScreenshotOptions.of("warm").disableCounterPrefix()
                    .withSize(WIDTH, HEIGHT).withDeltaTicks(1).withDestinationDir(output.resolve("warmup"));
                for (int i = 0; i < warm; i++) test.takeScreenshot(warmup);
                long frames = RENDERED_FRAMES.get() - before;
                require(frames >= warm, "Frame probe did not observe every warm render");
                test.runOnClient(client -> verifyState(client, scene, variant));
                test.takeScreenshot(TestScreenshotOptions.of(scene.id).disableCounterPrefix()
                    .withSize(WIDTH, HEIGHT).withDeltaTicks(1).withDestinationDir(output));
                manifest.append(String.format(Locale.ROOT,
                    "%s\t%.1f\t%.1f\t%.1f\t%d\t%d\t%d\t%s\t%d\t%d\t%d\t%s\t%s%n",
                    scene.id, scene.x, scene.y, scene.z, scene.yaw, scene.pitch, scene.time, scene.weather,
                    FOV, DISTANCE, warm, graphics, variant));
                Files.writeString(output.resolve("capture.tsv"), manifest, StandardCharsets.UTF_8);
                System.out.printf(Locale.ROOT, "TESTLAB_SCENE_CAPTURED=%s frames=%d variant=%s%n",
                    scene.id, frames, variant);
            }
        }
        System.out.println("TESTLAB_CAPTURE_PASS=" + variant + " scenes=" + selected.size());
    }

    private static void verifyState(Minecraft client, Scene scene, String variant) {
        require(client.level != null && client.player != null && client.gui.screen() == null,
            "Expected drawn world without a GUI screen");
        require(near(client.player.getX(), scene.x) && near(client.player.getY(), scene.y)
            && near(client.player.getZ(), scene.z)
            && near(client.player.getYRot(), scene.yaw) && near(client.player.getXRot(), scene.pitch),
            "Camera differs from the declared scene: " + scene.id);
        require(client.level.getDayTime() % 24000L == scene.time,
            "World time differs from the declared scene: " + scene.id);
        if ("baseline".equals(variant)) {
            require(!FabricLoader.getInstance().isModLoaded("iris")
                && !FabricLoader.getInstance().isModLoaded("sodium"), "Baseline cannot contain Iris or Sodium");
            return;
        }
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object instance = api.getMethod("getInstance").invoke(null);
            boolean loaded = Boolean.TRUE.equals(api.getMethod("isShaderPackInUse").invoke(instance));
            require(loaded == "noise".equals(variant), "Iris shader enablement did not match profile");
            if (loaded) {
                Object current = Class.forName("net.irisshaders.iris.Iris")
                    .getMethod("getCurrentPackName").invoke(null);
                require(PACK.equals(current), "Unexpected active shader pack: " + current);
                System.out.println("TESTLAB_IRIS_PACK_IN_USE=" + current);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Pinned Iris API did not match the capture harness", e);
        }
    }

    private static void setup(MinecraftServer server, Scene s) {
        cmd(server, "gamemode spectator @a");
        cmd(server, "weather " + s.weather);
        cmd(server, "time set " + s.time);
        // Seeded Fabric flat world. Synthetic geometry is authored here and
        // does not reuse any bundled commercial world or saved profile.
        fill(server, "-12 -61 -22 12 -60 7 minecraft:grass_block");
        fill(server, "-4 -59 -18 4 -59 7 minecraft:coarse_dirt");
        fill(server, "-4 -58 -17 -2 -57 -15 minecraft:stone");
        fill(server, "4 -58 -20 7 -57 -18 minecraft:mossy_cobblestone");
        // Stage at y=0 so scene framing does not depend on default superflat layers.
        fill(server, "-22 -2 -26 22 -1 12 minecraft:grass_block");
        fill(server, "-2 0 -21 2 0 8 minecraft:coarse_dirt");
        switch (s.id) {
            case "plains" -> {
                fill(server, "-13 0 -24 -8 3 -18 minecraft:stone");
                fill(server, "-15 0 -25 -11 1 -21 minecraft:andesite");
                fill(server, "7 0 -22 13 1 -16 minecraft:moss_block");
                trees(server, new int[][] {{-9,-14},{8,-9},{13,-19}});
            }
            case "forest" -> trees(server,
                new int[][] {{-9,-3},{-4,-4},{4,-6},{8,-9},{-8,-10},{-5,-14},
                             {2,-16},{8,-18},{-12,-19},{12,-21},{-6,-23}});
            case "shore" -> {
                fill(server, "-22 -1 -26 -4 -1 10 minecraft:sand");
                fill(server, "-22 0 -26 -7 0 7 minecraft:water");
                fill(server, "-5 0 -21 3 0 3 minecraft:sand");
                trees(server, new int[][] {{8,-7},{12,-15},{7,-20}});
                fill(server, "-7 0 -13 -3 1 -10 minecraft:smooth_stone");
            }
            case "night" -> {
                fill(server, "-9 0 -18 -8 5 -4 minecraft:deepslate_bricks");
                fill(server, "8 0 -15 9 5 -4 minecraft:deepslate_bricks");
                for (int i = 0; i < 5; i++) {
                    int z = -3 - i * 4;
                    cmd(server, "setblock -7 1 " + z + " minecraft:shroomlight");
                    cmd(server, "setblock 7 1 " + z + " minecraft:sea_lantern");
                }
            }
            case "storm" -> {
                fill(server, "-21 0 -24 -12 5 -18 minecraft:tuff");
                fill(server, "4 0 -18 7 4 -14 minecraft:oak_planks");
                fill(server, "3 5 -19 8 5 -13 minecraft:dark_oak_planks");
                fill(server, "-10 0 -15 -3 0 -3 minecraft:water");
                trees(server, new int[][] {{1,-9},{-12,-11},{11,-15}});
            }
        }
        cmd(server, String.format(Locale.ROOT, "tp @a %.1f %.1f %.1f %d %d",
            s.x, s.y, s.z, s.yaw, s.pitch));
    }

    private static void trees(MinecraftServer server, int[][] positions) {
        for (int i = 0; i < positions.length; i++) {
            int x = positions[i][0], z = positions[i][1], y = 4 + i % 3;
            fill(server, (x-2)+" "+y+" "+(z-2)+" "+(x+2)+" "+(y+1)+" "+(z+2)+" minecraft:oak_leaves[persistent=true]");
            fill(server, (x-1)+" "+(y+2)+" "+(z-1)+" "+(x+1)+" "+(y+2)+" "+(z+1)+" minecraft:oak_leaves[persistent=true]");
            fill(server, x+" 0 "+z+" "+x+" "+y+" "+z+" minecraft:oak_log");
        }
    }

    private static void fill(MinecraftServer server, String parameters) {
        cmd(server, "fill " + parameters);
    }
    private static void cmd(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(
            server.createCommandSourceStack().withSuppressedOutput(), command);
    }
    private static boolean near(double actual, double expected) { return Math.abs(actual - expected) < 0.025; }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
