package io.github.beykusy.testlab;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;

final class ShowcaseCapture {
    private static final int WIDTH=Hardware.option("width",1280), HEIGHT=Hardware.option("height",720), DISTANCE=Hardware.option("distance",12), SIM=Hardware.option("sim",8), FOV=Hardware.option("fov",70), WARM=48;
    private static final String PACK="NOISE-Shaders_v0.3.0.zip";
    private static final String PACK_SHA="6c4f469d365fc668f8c5cc9254aa932d0633b51a64bde6d554967620cf1d0138";
    private static final String PRESET="MEDIUM";
    private static final String TSV="scene\trepeat\tx\ty\tz\tyaw\tpitch\ttime\tweather\tfov\tdistance\twidth\theight\twarmframes\trenderer\tworld_seed\tsentinel\tobserved_frames\tvariant\n";

    private record Pose(Vec3 position, float yaw, float pitch, long time, String weather,
                        float fov, int distance, String sentinel) {}

    static void run(ClientGameTestContext test) throws IOException {
        boolean hw=Hardware.ENABLED;
        String variant=hw?"baseline":System.getProperty("testlab.variant");
        require(List.of("baseline","noise").contains(variant), "Showcase expects a paired recipe");
        String commit=System.getenv("TESTLAB_COMMIT");
        require(hw || commit != null && commit.matches("[0-9a-f]{40}"), "Showcase must record the exact Git checkout");
        String wanted=hw?Hardware.get("scene"):System.getProperty("testlab.showcase.scenes", "forest,shore");
        List<String> scenes=wanted.equals("all") ? ShowcaseLayout.IDS : Arrays.asList(wanted.split(","));
        require(!scenes.isEmpty() && ShowcaseLayout.IDS.containsAll(scenes)
            && scenes.stream().distinct().count()==scenes.size(), "Invalid showcase scene selection: "+wanted);
        var root=FabricLoader.getInstance().getGameDir().resolve("captures-showcase");
        Files.createDirectories(root);
        test.getInput().resizeWindow(WIDTH, HEIGHT);
        test.runOnClient(ShowcaseCapture::configureClient);
        String renderer=test.computeOnClient(client -> {
            var device=RenderSystem.getDevice().getDeviceInfo();
            if(hw) Hardware.device(client);
            else require(device.backendName().toLowerCase(Locale.ROOT).contains("vulkan")
                && device.name().toLowerCase(Locale.ROOT).contains("llvmpipe"),
                "Showcase must use the active Vulkan Mesa CPU device");
            return device.backendName()+" "+device.driverInfo()+" / "+device.name();
        });
        StringBuilder rows=new StringBuilder(TSV);
        var descriptions=new LinkedHashMap<String,String>();

        var failedScenes=new ArrayList<String>();
        for (String id : scenes) {
            System.out.printf("TESTLAB_SHOWCASE_BEGIN=%s variant=%s native=%dx%d%n",id,variant,WIDTH,HEIGHT);
            try (var world=test.worldBuilder().adjustSettings(creator -> {
                var preset=creator.getSettings().worldgenLoadContext().lookupOrThrow(Registries.WORLD_PRESET)
                    .getOrThrow(WorldPresets.NORMAL);
                creator.setWorldType(new net.minecraft.client.gui.screens.worldselection.WorldCreationUiState.WorldTypeEntry(preset));
                creator.setSeed(Long.toString(ShowcaseLayout.SEED));
                creator.setGenerateStructures(true);
                creator.getGameRules().set(GameRules.ADVANCE_TIME,false,null);
                creator.getGameRules().set(GameRules.ADVANCE_WEATHER,false,null);
                // Fixture placement can uproot grass; never spawn item sprites into the test world.
                creator.getGameRules().set(GameRules.BLOCK_DROPS,false,null);
                creator.getGameRules().set(GameRules.SPAWN_MOBS,false,null);
                creator.getGameRules().set(GameRules.RANDOM_TICK_SPEED,0,null);
            }).create()) {
                ShowcaseLayout.Shot shot=world.getServer().computeOnServer(server -> {
                    var level=server.overworld();
                    require(level.getSeed()==ShowcaseLayout.SEED && level.dimension().equals(Level.OVERWORLD),
                        "The generated natural world has the wrong seed or dimension");
                    server.getPlayerList().setViewDistance(DISTANCE);
                    server.getPlayerList().setSimulationDistance(SIM);
                    var staged=ShowcaseLayout.build(level,id);
                    System.out.printf(Locale.ROOT,"TESTLAB_TERRAIN_SHOT=%s %.2f %.2f %.2f yaw=%.2f pitch=%.2f witness=%s%n",id,staged.x(),staged.y(),staged.z(),staged.yaw(),staged.pitch(),staged.witness());
                    require(level.getBlockState(staged.witness()).is(staged.block()),
                        "Server scene witness absent "+id);
                    cmd(server,"gamemode spectator @a");
                    cmd(server,"time set "+staged.time());
                    cmd(server,"weather "+(staged.storm()?"thunder":"clear"));
                    cmd(server,staged.teleport());
                    require(server.getPlayerList().getSimulationDistance()==SIM, "Wrong server simulation distance");
                    return staged;
                });
                descriptions.put(id,shot.description());
                test.runOnClient(ShowcaseCapture::configureClient);
                test.waitFor(client -> client.player != null && client.level != null && client.gui.screen()==null
                    && near(client.player.getX(),shot.x()) && near(client.player.getY(),shot.y())
                    && near(client.player.getZ(),shot.z()) && weather(client,shot)
                    && client.level.getOverworldClockTime()%24000L==shot.time()
                    && client.level.getBlockState(shot.witness()).is(shot.block()), 900);
                // Fabric's optional download check assumes a square. Minecraft streams a
                // rounded view, so outer corners can never arrive at a large distance.
                test.getInput().lookAt(shot.yaw(),shot.pitch());
                test.runOnClient(client -> client.options.broadcastOptions());
                test.waitFor(client -> loadedCameraFootprint(client,shot),900);
                try {
                    world.getConnection().waitForChunksRender(false,420);
                } catch (AssertionError e) {
                    var ready=test.computeOnClient(c -> "loaded="+c.level.getChunkSource().getLoadedChunksCount()
                        +" meshQueueEmpty="+c.levelRenderer.hasRenderedAllSections());
                    throw new AssertionError("Scene mesh/light queue did not settle: "+id+" "+ready,e);
                }
                System.out.printf("TESTLAB_TERRAIN_READY=%s view=%d%n",id,DISTANCE);
                world.getServer().runOnServer(server -> server.tickRateManager().setFrozen(true));
                try {
                    test.waitFor(client -> client.level != null && client.level.tickRateManager().isFrozen(), 300);
                    test.getInput().lookAt(shot.yaw(),shot.pitch());
                    if(hw) {
                        Hardware.run(test,shot,()->verify(Minecraft.getInstance(),shot,variant));
                        continue;
                    }
                    String firstPhase=null;
                    for (int repeat=1;repeat<=2;repeat++) {
                        var warm=TestScreenshotOptions.of("warm").disableCounterPrefix().withSize(WIDTH,HEIGHT)
                            .withDeltaTicks(1).withDestinationDir(root.resolve("warmup"));
                        // A transiently empty mesh queue can precede frustum discovery or
                        // another lighting upload. Exercise the fixed camera between fences.
                        test.waitFor(client -> loadedCameraFootprint(client,shot),420);
                        world.getConnection().waitForChunksRender(false,420);
                        // Thunder changed mean luminance by 5.89 on the first cold
                        // pair. Give the weather/exposure path extra pre-roll, identically
                        // in both variants and both repeats. Do not relax the 5.0 limit.
                        int probes=shot.storm()?32:8;
                        for (int probe=0;probe<probes;probe++) test.takeScreenshot(warm);
                        int drained=world.getConnection().waitForChunksRender(false,420);
                        test.computeOnClient(client -> verify(client,shot,variant));
                        System.out.printf("TESTLAB_ROUNDED_VIEW_READY=%s r%d probes=%d mesh_wait=%d%n",id,repeat,probes,drained);
                        boolean timed=variant.equals("noise");
                        if (timed) test.runOnClient(client -> ShowcaseClock.start());
                        long startingFrame=SceneCapture.observedFrameCount();
                        // Each completed warm capture awaits Minecraft's own frame readback.
                        // Ambient render calls are also counted, but not confused with WARM.
                        for (int frame=0;frame<WARM;frame++) test.takeScreenshot(warm);
                        long observed=SceneCapture.observedFrameCount()-startingFrame;
                        require(world.getConnection().waitForChunksRender(false,420)==0,
                            "Lighting/mesh work still pending after the full warmup: "+id);
                        require(observed>=WARM,"Actual rendered frame count is below the completed warmups");
                        test.computeOnClient(client -> verify(client,shot,variant));
                        var before=timed?test.computeOnClient(client -> ShowcaseClock.sample()):null;
                        test.takeScreenshot(TestScreenshotOptions.of(id+"-r"+repeat).disableCounterPrefix()
                            .withSize(WIDTH,HEIGHT).withDeltaTicks(1).withDestinationDir(root));
                        Pose pose=test.computeOnClient(client -> verify(client,shot,variant));
                        if (timed) {
                            var after=test.computeOnClient(client -> ShowcaseClock.sample());
                            require(after.frames()>before.frames(),"Iris clock did not advance across screenshot");
                            String phase=before+" -> "+after;
                            System.out.printf("TESTLAB_IRIS_CLOCK=%s r%d %s%n",id,repeat,phase);
                            if (repeat==1) firstPhase=phase;
                            else require(phase.equals(firstPhase),"Different Iris phase across repeats: "+id);
                            test.runOnClient(client -> ShowcaseClock.stop());
                        }
                        rows.append(String.format(Locale.ROOT,
                            "%s\t%d\t%.3f\t%.3f\t%.3f\t%.2f\t%.2f\t%d\t%s\t%.2f\t%d\t%d\t%d\t%d\t%s\t%d\t%s\t%d\t%s%n",
                            id,repeat,pose.position.x(),pose.position.y(),pose.position.z(),pose.yaw,pose.pitch,
                            pose.time,pose.weather,pose.fov,pose.distance,WIDTH,HEIGHT,WARM,renderer,
                            ShowcaseLayout.SEED,pose.sentinel,observed,variant));
                        Files.writeString(root.resolve("capture.tsv"),rows,StandardCharsets.UTF_8);
                        writeSidecar(root,commit,variant,descriptions);
                        System.out.printf("TESTLAB_SHOWCASE_CAPTURE=%s r%d warm=%d observed=%d%n",id,repeat,WARM,observed);
                    }
                } finally {
                    if (variant.equals("noise")) test.runOnClient(client -> ShowcaseClock.stop());
                    world.getServer().runOnServer(server -> server.tickRateManager().setFrozen(false));
                }
            } catch (AssertionError | RuntimeException e) {
                failedScenes.add(id);
                System.err.printf("TESTLAB_SHOWCASE_SCENE_REJECTED=%s variant=%s reason=%s%n",id,variant,e.getMessage());
                e.printStackTrace(System.err);
            }
        }
        require(failedScenes.isEmpty(),"Incomplete candidate scenes: "+failedScenes);
        System.out.printf("TESTLAB_SHOWCASE_PASS=%s scenes=%d native=%dx%d%n",variant,scenes.size(),WIDTH,HEIGHT);
    }

    private static boolean loadedCameraFootprint(Minecraft client,ShowcaseLayout.Shot shot) {
        if (client.level==null || client.player==null) return false;
        // Use the game's actual rounded view, not a few rays rounded to a cardinal
        // direction. Include every visible chunk even for steep or oblique cameras.
        int cx=((int)Math.floor(shot.x()))>>4, cz=((int)Math.floor(shot.z()))>>4;
        for (int x=cx-DISTANCE;x<=cx+DISTANCE;x++) {
            for (int z=cz-DISTANCE;z<=cz+DISTANCE;z++) {
                if (ChunkTrackingView.isInViewDistance(cx,cz,DISTANCE,x,z)
                        && client.level.getChunk(x,z,ChunkStatus.FULL,false)==null) return false;
            }
        }
        return true;
    }

    private static void configureClient(Minecraft client) {
        client.options.renderDistance().set(DISTANCE);
        client.options.simulationDistance().set(SIM);
        client.options.fov().set(FOV);
        client.options.fovEffectScale().set(0.0);
        client.options.bobView().set(false);
        client.options.gamma().set(0.5);
        client.options.setCameraType(CameraType.FIRST_PERSON);
        if (!client.gui.hud.isHidden()) client.gui.hud.toggle();
    }

    private static void writeSidecar(Path root,String commit,String variant,Map<String,String> descriptions) throws IOException {
        var config=new LinkedHashMap<String,Object>();
        config.put("schema",1);
        config.put("source_commit",commit);
        config.put("minecraft","26.3");
        config.put("variant",variant);
        config.put("width",WIDTH);
        config.put("height",HEIGHT);
        config.put("fallback_reason",null);
        config.put("graphics",Map.of("simulation_distance",SIM,"view_distance",DISTANCE,"frame_delta",1,
            "fov",FOV,"hud","hidden","gamma",0.5,"world_dimension","minecraft:overworld",
            "world_ticks","frozen after weather settles","repeat_strategy","per repeat: rounded view, mesh fence, 8 probes (32 thunder), mesh fence, 48 warmups, idle mesh check, pose held"));
        config.put("animation_clock", variant.equals("noise")?"Iris 1.12.3: 16 ms per render from warmup; see TESTLAB_IRIS_CLOCK":"Minecraft frozen world");
        config.put("pack",variant.equals("noise")?Map.of("name",PACK,"sha256",PACK_SHA,"preset",PRESET):null);
        config.put("scene_descriptions",descriptions);
        Files.writeString(root.resolve("showcase.json"),
            new GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(config)+"\n",StandardCharsets.UTF_8);
    }

    private static Pose verify(Minecraft client,ShowcaseLayout.Shot shot,String variant) {
        require(client.level!=null && client.player!=null && client.gui.screen()==null && client.gui.hud.isHidden()
            && client.getCameraEntity()==client.player && client.options.getCameraType().isFirstPerson()
            && client.level.dimension().equals(Level.OVERWORLD) && client.level.tickRateManager().isFrozen(),
            "Showcase did not have frozen, first-person, overlay-free gameplay");
        var camera=client.gameRenderer.mainCamera();
        var pos=camera.position();
        require(near(pos.x(),shot.x()) && near(pos.z(),shot.z()) && near(pos.y(),client.player.getEyeY())
            && near(wrap(camera.yRot()-shot.yaw()),0) && near(camera.xRot(),shot.pitch()),
            "Captured camera differed: "+shot.id()+" "+pos+" yaw="+camera.yRot()+" pitch="+camera.xRot());
        long clock=client.level.getOverworldClockTime()%24000L;
        float fov=camera.getFov();
        int distance=client.options.getEffectiveRenderDistance();
        require(clock==shot.time() && near(fov,FOV) && distance==DISTANCE && weather(client,shot)
            && client.options.simulationDistance().get()==SIM && near(client.options.gamma().get(),.5)
            && loadedCameraFootprint(client,shot)
            && client.level.getBlockState(shot.witness()).is(shot.block()),
            "Mismatched scene inputs: "+shot.id()+" time="+clock+" FOV="+fov+" distance="+distance);
        var target=Vec3.atCenterOf(shot.witness()).subtract(pos);
        double depth=dot(target,camera.forwardVector()), horizontal=dot(target,camera.leftVector()),
            vertical=dot(target,camera.upVector());
        double limit=depth*Math.tan(Math.toRadians(fov*.5));
        require(depth>0 && Math.abs(horizontal)<limit*WIDTH/HEIGHT && Math.abs(vertical)<limit,
            "Verified landmark is outside the actual camera frustum: "+shot.id());
        if(Hardware.ENABLED) Hardware.shader();
        else verifyShader(variant);
        return new Pose(pos,wrap(camera.yRot()),camera.xRot(),clock,
            client.level.isThundering()?"thunder":client.level.isRaining()?"rain":"clear",
            fov,distance,client.level.getBlockState(shot.witness()).getBlock().toString());
    }

    private static void verifyShader(String variant) {
        if (variant.equals("baseline")) {
            require(!FabricLoader.getInstance().isModLoaded("iris")
                && !FabricLoader.getInstance().isModLoaded("sodium"),"Baseline is not the vanilla renderer");
            return;
        }
        try {
            Class<?> api=Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object instance=api.getMethod("getInstance").invoke(null);
            Class<?> iris=Class.forName("net.irisshaders.iris.Iris");
            require(Boolean.TRUE.equals(api.getMethod("isShaderPackInUse").invoke(instance))
                && !Boolean.TRUE.equals(iris.getMethod("isFallback").invoke(null))
                && PACK.equals(iris.getMethod("getCurrentPackName").invoke(null)),
                "NOISE was not active or Iris substituted its fallback");
            Object pack=((Optional<?>)iris.getMethod("getCurrentPack").invoke(null)).orElseThrow();
            require("Profile: MEDIUM (+0 options changed by user)".equals(
                pack.getClass().getMethod("getProfileInfo").invoke(pack)),
                "The running Iris profile was not the exact requested MEDIUM preset");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Pinned Iris receipt API did not match",e);
        }
    }

    private static void cmd(MinecraftServer server,String command) {
        boolean[] success={false};
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput()
            .withCallback((succeeded,count)->success[0]|=succeeded),command);
        require(success[0],"World action failed: "+command);
    }
    private static double dot(Vec3 v,org.joml.Vector3fc dir) { return v.x()*dir.x()+v.y()*dir.y()+v.z()*dir.z(); }
    private static boolean near(double a,double b) { return Math.abs(a-b)<.035; }
    private static float wrap(float yaw) { return (yaw+540)%360-180; }
    private static boolean weather(Minecraft c,ShowcaseLayout.Shot s) {
        return s.storm()?c.level.isRaining() && c.level.isThundering()
            && c.level.getRainLevel(1)>.98F && c.level.getThunderLevel(1)>.98F
            :!c.level.isRaining() && !c.level.isThundering() && c.level.getRainLevel(1)<.02F;
    }
    private static void require(boolean value,String reason) { if (!value) throw new AssertionError(reason); }
}
