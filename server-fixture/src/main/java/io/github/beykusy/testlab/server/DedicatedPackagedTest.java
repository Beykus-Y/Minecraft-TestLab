package io.github.beykusy.testlab.server;

import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.Container;

public final class DedicatedPackagedTest {
    @GameTest
    public void publishedModsAndRealCommand(GameTestHelper test) {
        var loader = FabricLoader.getInstance();
        test.assertTrue(loader.getEnvironmentType() == EnvType.SERVER,
            "The GameTest must execute in a Fabric server process");
        test.assertTrue("0.1.0-alpha.2".equals(version("hopperwright"))
            && "0.1.0-alpha.2".equals(version("packorigin"))
            && "0.169.3+26.4".equals(version("fabric-api")),
            "An unexpected mod version was loaded");
        var machine = BuiltInRegistries.BLOCK
            .getValue(Identifier.fromNamespaceAndPath("hopperwright", "automatic_stonecutter"));
        var pos = new BlockPos(2, 2, 2);
        test.assertTrue(machine != null, "Hopperwright block missing from the server registry");
        test.setBlock(pos, machine);
        test.assertTrue(test.getBlockState(pos).is(machine)
            && test.getLevel().getBlockEntity(test.absolutePos(pos)) instanceof Container,
            "Hopperwright must create an inventory block entity in the actual GameTest world");
        System.out.println("TESTLAB_GAMETEST_HOPPER_CONTAINER");

        var server = test.getLevel().getServer();
        var result = new boolean[] {false};
        var source = server.createCommandSourceStack()
            .withCallback((succeeded, count) -> result[0] |= succeeded);
        server.getCommands().performPrefixedCommand(source,
            "packorigin recipe minecraft:stone_slab_from_stone_stonecutting");
        test.assertTrue(result[0], "PackOrigin command must execute in the real dedicated GameTest process");
        System.out.println("TESTLAB_GAMETEST_MOD_COMMAND_PASSED");
        test.succeed();
    }

    private static String version(String id) {
        return FabricLoader.getInstance().getModContainer(id).orElseThrow()
            .getMetadata().getVersion().getFriendlyString();
    }
}
