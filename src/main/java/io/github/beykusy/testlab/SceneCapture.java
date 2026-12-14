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
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

public final class SceneCapture implements FabricClientGameTest {
    private static final AtomicLong RENDERED_FRAMES = new AtomicLong();
    public static void onRenderedFrame() { RENDERED_FRAMES.incrementAndGet(); }
    static long observedFrameCount() { return RENDERED_FRAMES.get(); }
    private static final String PACK = "NOISE-Shaders_v0.3.0.zip";
    private static final int WIDTH = 640, HEIGHT = 360, FOV = 70, DISTANCE = 5;
    private static final List<Scene> SCENES = List.of(
        new Scene("plains", 0.5, 6, 9.5, 168, 12, 3000, "clear"),
        new Scene("forest", 0.5, 3, 5.5, 179, 6, 4500, "clear"),
        new Scene("shore", 4.5, 4, 6.5, 135, 13, 11600, "clear"),
        new Scene("night", 0.5, 3, 6.5, 179, 7, 17000, "clear"),
        new Scene("storm", -3.5, 4, 6.5, 176, 12, 6500, "thunder")
    );
    private record Scene(String id, double x, double y, double z, int yaw,
                         int pitch, int time, String weather) { }
    private record VerifiedCamera(double x, double y, double z, float yaw,
                                  float pitch, long time, String weather,
                                  float fov, int distance, String sentinel) { }

    @Override public void runTest(ClientGameTestContext test) {
        try {
            if (Hardware.ENABLED || Boolean.getBoolean("testlab.showcase")) ShowcaseCapture.run(test);
            else runCapture(test);
        }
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
        String expectedBackend = System.getProperty("testlab.backend", "opengl");
        String graphics = test.computeOnClient(client -> {
            var device = RenderSystem.getDevice().getDeviceInfo();
            String renderer = device.name();
            require(device.backendName().toLowerCase(Locale.ROOT).contains(expectedBackend)
                && renderer.toLowerCase(Locale.ROOT).contains("llvmpipe"),
                "Expected active " + expectedBackend + " software Mesa, got " + device.backendName() + " / " + renderer);
            var extensions = device.underlyingExtensions();
            System.out.printf(Locale.ROOT, "TESTLAB_RENDERER=%s %s / %s compute_extension=%s image_extension=%s%n",
                device.backendName(), device.driverInfo(), renderer, extensions.contains("GL_ARB_compute_shader"),
                extensions.contains("GL_ARB_shader_image_load_store"));
            return device.backendName() + " " + device.driverInfo() + " / " + renderer;
        });
        StringBuilder manifest = new StringBuilder(
            "scene\tx\ty\tz\tyaw\tpitch\ttime\tweather\tfov\tdistance\twarmframes\trenderer\tsentinel\tobserved_frames\tvariant\n");

        for (Scene scene : selected) {
            System.out.println("TESTLAB_SCENE_BEGIN=" + scene.id + " variant=" + variant);
            try (var world = test.worldBuilder().setUseConsistentSettings(true).create()) {
                world.getConnection().waitForChunksRender();
                test.runOnClient(client -> {
                    client.options.renderDistance().set(DISTANCE);
                    client.options.fov().set(FOV);
                    client.options.fovEffectScale().set(0.0);
                    client.options.bobView().set(false);
                    client.options.setCameraType(CameraType.FIRST_PERSON);
                    if (!client.gui.hud.isHidden()) client.gui.hud.toggle();
                });
                System.out.println("TESTLAB_WORLD_READY=" + scene.id);
                world.getServer().runOnServer(server -> setup(server, scene));
                System.out.println("TESTLAB_SETUP_APPLIED=" + scene.id);
                test.waitTicks(4);
                world.getConnection().waitForChunksRender();
                test.waitFor(client -> client.player != null && client.gui.screen() == null
                    && near(client.player.getX(), scene.x) && near(client.player.getY(), scene.y)
                    && near(client.player.getZ(), scene.z)
                    && client.level != null && client.level.getOverworldClockTime() % 24000L == scene.time
                    && weatherReady(client, scene)
                    && client.level.getBlockState(sentinelPos(scene)).is(sentinelBlock(scene)), 400);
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
                test.computeOnClient(client -> verifyState(client, scene, variant, false));
                test.takeScreenshot(TestScreenshotOptions.of(scene.id).disableCounterPrefix()
                    .withSize(WIDTH, HEIGHT).withDeltaTicks(1).withDestinationDir(output));
                VerifiedCamera captured = test.computeOnClient(client -> verifyState(client, scene, variant, true));
                manifest.append(String.format(Locale.ROOT,
                    "%s\t%.3f\t%.3f\t%.3f\t%.2f\t%.2f\t%d\t%s\t%.2f\t%d\t%d\t%s\t%s\t%d\t%s%n",
                    scene.id, captured.x, captured.y, captured.z, captured.yaw, captured.pitch,
                    captured.time, captured.weather, captured.fov, captured.distance,
                    warm, graphics, captured.sentinel, frames, variant));
                Files.writeString(output.resolve("capture.tsv"), manifest, StandardCharsets.UTF_8);
                System.out.printf(Locale.ROOT, "TESTLAB_SCENE_CAPTURED=%s frames=%d variant=%s%n",
                    scene.id, frames, variant);
            }
        }
        System.out.println("TESTLAB_CAPTURE_PASS=" + variant + " scenes=" + selected.size());
    }

    private static VerifiedCamera verifyState(Minecraft client, Scene scene, String variant, boolean recordPack) {
        require(client.level != null && client.player != null && client.gui.screen() == null
            && client.gui.hud.isHidden() && client.getCameraEntity() == client.player
            && client.options.getCameraType().isFirstPerson(),
            "Expected drawn first-person world with no GUI");
        var camera = client.gameRenderer.mainCamera();
        var position = camera.position();
        require(near(position.x(), scene.x) && near(position.y(), client.player.getEyeY())
            && near(position.z(), scene.z)
            && near(camera.yRot(), scene.yaw) && near(camera.xRot(), scene.pitch),
            "Rendered camera differs from the declared scene: " + scene.id + " / " + position
            + " yaw=" + camera.yRot() + " pitch=" + camera.xRot());
        int distance = client.options.getEffectiveRenderDistance();
        float fov = camera.getFov();
        long time = client.level.getOverworldClockTime() % 24000L;
        require(time == scene.time && distance == DISTANCE && near(fov, FOV) && weatherReady(client, scene)
            && client.level.getBlockState(sentinelPos(scene)).is(sentinelBlock(scene)),
            "Actual world state or graphics options differ: " + scene.id
            + " time=" + time + " distance=" + distance + " fov=" + fov);
        String weather = client.level.isThundering() ? "thunder" : client.level.isRaining() ? "rain" : "clear";
        var target = net.minecraft.world.phys.Vec3.atCenterOf(sentinelPos(scene)).subtract(position);
        var forward = camera.forwardVector();
        var left = camera.leftVector();
        var up = camera.upVector();
        double depth = target.x() * forward.x() + target.y() * forward.y() + target.z() * forward.z();
        double horizontal = target.x() * left.x() + target.y() * left.y() + target.z() * left.z();
        double vertical = target.x() * up.x() + target.y() * up.y() + target.z() * up.z();
        double yLimit = depth * Math.tan(Math.toRadians(fov * .5));
        require(depth > 0 && Math.abs(vertical) < yLimit && Math.abs(horizontal) < yLimit * WIDTH / HEIGHT,
            "The rendered camera does not frame the verified geometry: " + scene.id);
        var snapshot = new VerifiedCamera(position.x(), position.y(), position.z(),
            camera.yRot(), camera.xRot(), time, weather, fov, distance,
            client.level.getBlockState(sentinelPos(scene)).getBlock().toString());
        if ("baseline".equals(variant)) {
            require(!FabricLoader.getInstance().isModLoaded("iris")
                && !FabricLoader.getInstance().isModLoaded("sodium"), "Baseline cannot contain Iris or Sodium");
            return snapshot;
        }
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object instance = api.getMethod("getInstance").invoke(null);
            boolean loaded = Boolean.TRUE.equals(api.getMethod("isShaderPackInUse").invoke(instance));
            require(loaded == "noise".equals(variant), "Iris shader enablement did not match profile");
            if (loaded) {
                Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
                Object current = iris.getMethod("getCurrentPackName").invoke(null);
                require(PACK.equals(current) && !Boolean.TRUE.equals(iris.getMethod("isFallback").invoke(null)),
                    "Unexpected active shader pack or Iris fallback: " + current);
                if (recordPack) {
                    var pack = (java.util.Optional<?>) iris.getMethod("getCurrentPack").invoke(null);
                    Object active = pack.orElseThrow();
                    Class<?> features = Class.forName("net.irisshaders.iris.features.FeatureFlags");
                    var hasFeature = active.getClass().getMethod("hasFeature", features);
                    System.out.println("TESTLAB_IRIS_FEATURES=COMPUTE_SHADERS:"
                        + hasFeature.invoke(active, features.getField("COMPUTE_SHADERS").get(null))
                        + " CUSTOM_IMAGES:" + hasFeature.invoke(active, features.getField("CUSTOM_IMAGES").get(null)));
                    System.out.println("TESTLAB_IRIS_PROFILE=" + active.getClass().getMethod("getProfileInfo").invoke(active));
                    System.out.println("TESTLAB_IRIS_PACK_IN_USE=" + current);
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Pinned Iris API did not match the capture harness", e);
        }
        return snapshot;
    }

    private static boolean weatherReady(Minecraft client, Scene scene) {
        boolean storm = "thunder".equals(scene.weather);
        return storm ? client.level.isRaining() && client.level.isThundering()
            && client.level.getRainLevel(1.0F) > .98F && client.level.getThunderLevel(1.0F) > .98F
            : !client.level.isRaining() && !client.level.isThundering()
            && client.level.getRainLevel(1.0F) < .02F;
    }

    private static BlockPos sentinelPos(Scene scene) {
        return switch (scene.id) {
            case "plains" -> new BlockPos(-9, 2, -23);
            case "forest" -> new BlockPos(-4, 0, -4);
            case "shore" -> new BlockPos(-18, 0, 0);
            case "night" -> new BlockPos(7, 1, -3);
            case "storm" -> new BlockPos(-20, 1, -21);
            default -> throw new AssertionError("Missing world sentinel");
        };
    }

    private static Block sentinelBlock(Scene scene) {
        return switch (scene.id) {
            case "plains" -> Blocks.STONE;
            case "forest" -> Blocks.OAK_LOG;
            case "shore" -> Blocks.WATER;
            case "night" -> Blocks.SEA_LANTERN;
            case "storm" -> Blocks.TUFF;
            default -> throw new AssertionError("Missing world sentinel");
        };
    }

    private static void setup(MinecraftServer server, Scene s) {
        cmd(server, "gamemode spectator @a");
        cmd(server, "weather " + s.weather);
        cmd(server, "time set " + s.time);
        // Synthetic geometry, not a bundled commercial world or saved profile.
        // Set y=0 fixtures independent of the superflat world's base layers.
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
        var level = server.overworld();
        var actualBlock = level.getBlockState(sentinelPos(s));
        require(actualBlock.is(sentinelBlock(s)), "Server sentinel missing " + s.id
            + " at " + sentinelPos(s) + " got " + actualBlock + " expected " + sentinelBlock(s));
        require(level.getOverworldClockTime() % 24000L == s.time
            && server.getWeatherData().isRaining() == "thunder".equals(s.weather)
            && server.getWeatherData().isThundering() == "thunder".equals(s.weather),
            "Server did not apply the requested time/weather: " + s.id);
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
        boolean[] succeeded = {false};
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack()
            .withSuppressedOutput().withCallback((success, count) -> succeeded[0] |= success), command);
        require(succeeded[0], "World fixture command failed: " + command);
    }
    private static boolean near(double actual, double expected) { return Math.abs(actual - expected) < 0.025; }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
