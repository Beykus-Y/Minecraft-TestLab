package io.github.beykusy.testlab1211;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.lwjgl.opengl.GL11;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;

public final class NightFixture implements ClientModInitializer {
    private static final long SEED = 210130L;
    private static final long TIME = 18000L;
    private static final int FLOOR = 82;
    private static final BlockPos LEFT = new BlockPos(-4, FLOOR + 2, 4);
    private static final BlockPos RIGHT = new BlockPos(4, FLOOR + 2, 4);
    private static final BlockPos SEA = new BlockPos(0, FLOOR + 2, 10);
    private static final String PACK = "NOISE-under-test.zip";

    private final Properties expected = new Properties();
    private boolean started;
    private boolean requested;
    private boolean finished;
    private boolean first;
    private int frames;
    private volatile boolean placed;

    @Override public void onInitializeClient() {
        if (!Boolean.getBoolean("testlab1211")) return;
        try (var in = Files.newInputStream(FabricLoader.getInstance().getGameDir().resolve("requested.properties"))) {
            expected.load(in);
        } catch (Exception e) {
            throw new IllegalStateException("Prepared proof inputs missing", e);
        }
        WorldRenderEvents.END.register(context -> {
            if (placed && matches(Minecraft.getInstance())) ++frames;
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(Minecraft client) {
        if (finished) return;
        if (!started && client.screen instanceof TitleScreen) {
            started = true;
            String name = "TestLab Night 1211";
            var settings = new LevelSettings(name, GameType.CREATIVE, false, Difficulty.PEACEFUL,
                false, new GameRules(), WorldDataConfiguration.DEFAULT);
            client.options.hideGui = true;
            client.createWorldOpenFlows().createFreshLevel("testlab-night-1211", settings,
                new WorldOptions(SEED, false, false),
                registry -> registry.registryOrThrow(Registries.WORLD_PRESET)
                    .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),
                client.screen);
            return;
        }
        if (!requested && client.player != null && client.getSingleplayerServer() != null && client.screen == null) {
            requested = true;
            var server = client.getSingleplayerServer();
            var id = client.player.getUUID();
            server.execute(() -> {
                var player = server.getPlayerList().getPlayer(id);
                if (player == null) throw new IllegalStateException("No fixture player");
                var level = player.serverLevel();
                level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
                level.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
                level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
                level.setDayTime(TIME);
                level.setWeatherParameters(12000, 0, false, false);
                createRoom(level);
                player.teleportTo(level, 0.5D, FLOOR + 1D, -6.5D, 0F, 5F);
                placed = true;
            });
            return;
        }
        if (frames < 28 || !matches(client)) return;
        try {
            if (!first) {
                String renderer = GL11.glGetString(GL11.GL_RENDERER);
                String driver = GL11.glGetString(GL11.GL_VERSION);
                check(renderer != null && renderer.toLowerCase(Locale.ROOT).contains("llvmpipe"),
                    "Not the approved CPU OpenGL renderer: " + renderer);
                System.out.println("TESTLAB_OPENGL=" + driver + " | " + renderer);
                System.out.println("TESTLAB_JAVA=" + Runtime.version());
                var loader = FabricLoader.getInstance();
                for (String id : new String[] {"minecraft", "fabricloader", "iris", "sodium"}) {
                    System.out.println("TESTLAB_MOD=" + id + ":" + loader.getModContainer(id).orElseThrow()
                        .getMetadata().getVersion().getFriendlyString());
                }
                if (!pipelineActive()) {
                    System.out.println("TESTLAB_IRIS_FALLBACK_REJECTED");
                    finished = true;
                    client.stop();
                    return;
                }
                recordActivePack();
                save(client, "night.png");
                first = true;
                return;
            }
            if (frames < 36) return;
            check(pipelineActive(), "Iris fallback became active after first frame");
            save(client, "night-repeat.png");
            finished = true;
            System.out.printf(Locale.ROOT,
                "TESTLAB_NIGHT_PASS=seed:%d time:%d xyz:%.1f,%.1f,%.1f yaw:%.1f pitch:%.1f warm:%d%n",
                SEED, client.level.getDayTime(), client.player.getX(), client.player.getY(),
                client.player.getZ(), client.player.getYRot(), client.player.getXRot(), frames);
            client.stop();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot verify actual 1.21.1 Iris frame", e);
        }
    }

    private static boolean pipelineActive() throws ReflectiveOperationException {
        Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
        Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
        return Boolean.TRUE.equals(api.getMethod("isShaderPackInUse").invoke(api.getMethod("getInstance").invoke(null)))
            && !Boolean.TRUE.equals(iris.getMethod("isFallback").invoke(null))
            && PACK.equals(iris.getMethod("getCurrentPackName").invoke(null));
    }

    private void recordActivePack() throws ReflectiveOperationException {
        Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
        var pack = ((Optional<?>) iris.getMethod("getCurrentPack").invoke(null)).orElseThrow();
        Class<?> flags = Class.forName("net.irisshaders.iris.features.FeatureFlags");
        var has = pack.getClass().getMethod("hasFeature", flags);
        boolean compute = Boolean.TRUE.equals(has.invoke(pack, flags.getField("COMPUTE_SHADERS").get(null)));
        boolean images = Boolean.TRUE.equals(has.invoke(pack, flags.getField("CUSTOM_IMAGES").get(null)));
        Object opts = pack.getClass().getMethod("getShaderPackOptions").invoke(pack);
        Object values = opts.getClass().getMethod("getOptionValues").invoke(opts);
        String voxel = String.valueOf(values.getClass().getMethod("getStringValueOrDefault", String.class)
            .invoke(values, "VOXEL_LIGHTING"));
        check(expected.getProperty("VOXEL_LIGHTING").equals(voxel), "Unexpected effective voxel setting: " + voxel);
        check(voxel.equals("0") || (compute && images), "Voxel flags unsupported");
        System.out.println("TESTLAB_IRIS_PACK_IN_USE=" + PACK);
        System.out.println("TESTLAB_IRIS_FEATURES=COMPUTE_SHADERS:" + compute + " CUSTOM_IMAGES:" + images);
        System.out.println("TESTLAB_IRIS_PROFILE=" + pack.getClass().getMethod("getProfileInfo").invoke(pack));
        System.out.println("TESTLAB_EFFECTIVE_VOXEL=" + voxel);
    }

    private static boolean matches(Minecraft client) {
        if (client.level == null || client.player == null || client.screen != null || client.getSingleplayerServer() == null) return false;
        return client.level.getDayTime() == TIME && !client.level.isRaining()
            && Math.abs(client.player.getX() - 0.5) < .02 && Math.abs(client.player.getY() - (FLOOR + 1D)) < .02
            && Math.abs(client.player.getZ() + 6.5) < .02 && Math.abs(client.player.getYRot()) < .02
            && Math.abs(client.player.getXRot() - 5) < .02
            && client.level.getBlockState(LEFT).is(Blocks.TORCH) && client.level.getBlockState(RIGHT).is(Blocks.SOUL_TORCH)
            && client.level.getBlockState(SEA).is(Blocks.SEA_LANTERN);
    }

    private static void createRoom(ServerLevel level) {
        for (int x = -10; x <= 10; x++) for (int z = -9; z <= 18; z++) {
            put(level, new BlockPos(x, FLOOR, z),
                (x + z) % 4 == 0 ? Blocks.POLISHED_DEEPSLATE : Blocks.STONE_BRICKS);
            if (Math.abs(x) == 10 || z == 18) for (int y = FLOOR + 1; y <= FLOOR + 5; y++) {
                put(level, new BlockPos(x, y, z), y == FLOOR + 5 ? Blocks.POLISHED_DEEPSLATE : Blocks.STONE_BRICKS);
            }
        }
        for (int dx : new int[] {-4, 4}) {
            put(level, new BlockPos(dx, FLOOR + 1, 4), Blocks.CHISELED_STONE_BRICKS);
            for (int y = FLOOR + 1; y <= FLOOR + 5; y++) {
                put(level, new BlockPos(dx, y, 13), Blocks.COBBLED_DEEPSLATE);
            }
        }
        put(level, LEFT, Blocks.TORCH);
        put(level, RIGHT, Blocks.SOUL_TORCH);
        put(level, SEA.below(), Blocks.POLISHED_DEEPSLATE);
        put(level, SEA, Blocks.SEA_LANTERN);
    }

    private static void put(ServerLevel level, BlockPos pos, Block block) {
        level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_ALL);
    }

    private static void save(Minecraft client, String filename) throws Exception {
        Path out = FabricLoader.getInstance().getGameDir().resolve("captures").resolve(filename);
        Files.createDirectories(out.getParent());
        try (var image = Screenshot.takeScreenshot(client.getMainRenderTarget())) {
            check(image.getWidth() == 768 && image.getHeight() == 432, "Unexpected framebuffer size");
            image.writeToFile(out);
        }
    }

    private static void check(boolean yes, String message) {
        if (!yes) throw new IllegalStateException(message);
    }
}
