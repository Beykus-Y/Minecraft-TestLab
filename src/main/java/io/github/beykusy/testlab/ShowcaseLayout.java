package io.github.beykusy.testlab;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

final class ShowcaseLayout {
    static final long SEED = 3481952263L;
    static final List<String> IDS = List.of("forest", "shore");
    record Shot(String id, String description, double x, double y, double z, float yaw,
                float pitch, int time, boolean storm, BlockPos witness, Block block) {
        String teleport() {
            return String.format(Locale.ROOT, "tp @a %.3f %.3f %.3f %.3f %.3f", x, y, z, yaw, pitch);
        }
    }

    private record Choice(int x, int z, int y, Direction ahead, int score) {}

    static Shot build(ServerLevel level, String id) {
        return switch (id) {
            case "forest" -> forest(level);
            case "shore" -> shore(level);
            default -> throw new IllegalArgumentException("Unimplemented showcase scene " + id);
        };
    }

    private static BlockPos locate(ServerLevel level, Predicate<Holder<Biome>> predicate) {
        var match = level.findClosestBiome3d(predicate, new BlockPos(0, 70, 0), 3072, 32, 24);
        if (match == null) throw new AssertionError("Seeded biome not found in the 3072-block search limit");
        return match.getFirst();
    }

    private static Shot forest(ServerLevel level) {
        BlockPos biome = locate(level, b -> b.is(BiomeTags.IS_FOREST) || b.is(BiomeTags.IS_TAIGA));
        int x=biome.getX(),z=biome.getZ();
        Direction ahead=Direction.SOUTH,side=ahead.getClockWise();
        int raw=ground(level,x,z),min=level.getSeaLevel()+1;
        int eyeFloor=Math.max(min,raw);
        System.out.printf("TESTLAB_TERRAIN=forest anchor=%d,%d natural_floor=%d floor=%d sea=%d%n",
            x,z,raw,eyeFloor,level.getSeaLevel());
        // Authored small clearing tied to the natural biome. Keep surrounding terrain,
        // slope and trees rather than putting the route on an elevated flat fixture.
        for(int d=-4;d<=51;d++) {
            int bend=(int)Math.round(3*Math.sin(d/13.0));
            for(int s=-5;s<=5;s++) {
                if (Math.abs(s)>2 && d>5) continue;
                BlockPos at=offset(x,z,eyeFloor,ahead,side,d,bend+s);
                int local=ground(level,at.getX(),at.getZ());
                int lower=Math.min(eyeFloor+5,Math.max(min-(Math.abs(s)>2?1:0),local));
                int floor=d<5?eyeFloor:lower;
                for(int y=Math.min(floor,local);y<floor;y++) set(level,at.atY(y),Blocks.STONE);
                set(level,at.atY(floor),Math.abs(s)>2?Blocks.GRASS_BLOCK:
                    (Math.floorMod(d*5+s*7,9)<3?Blocks.MOSSY_COBBLESTONE:
                    d%7==0?Blocks.PODZOL:Blocks.COARSE_DIRT));
                for(int y=floor+1;y<=floor+(d<10?5:3);y++) set(level,at.atY(y),Blocks.AIR);
            }
        }
        // Irregular rooted clumps supplement native growth; every place and
        // canopy shape is produced from world blocks, not composed image pixels.
        int[][] trees={{4,-7,11},{7,8,9},{12,-5,12},{15,11,8},{19,-9,10},{26,6,12},
                       {32,-8,13},{34,14,9},{41,-13,10},{43,8,13},{49,-5,9},{55,15,12}};
        for(int[] tree:trees) {
            BlockPos foot=offset(x,z,eyeFloor,ahead,side,tree[0],tree[1]);
            int floor=ground(level,foot.getX(),foot.getZ());
            if(floor<level.getSeaLevel()-1||floor>eyeFloor+14) continue;
            var log=tree[1]%2==0?Blocks.SPRUCE_LOG:Blocks.DARK_OAK_LOG;
            var leaves=tree[1]%2==0?Blocks.SPRUCE_LEAVES:Blocks.DARK_OAK_LEAVES;
            for(int h=1;h<=tree[2];h++) set(level,foot.atY(floor+h),log);
            for(int h=tree[2]-5;h<=tree[2]+1;h++) {
                int radius=h>=tree[2]?1:(tree[1]%2==0?2:3);
                for(int dx=-radius;dx<=radius;dx++) for(int dz=-radius;dz<=radius;dz++) {
                    if((dx==0&&dz==0&&h<=tree[2])||dx*dx+dz*dz>radius*radius+1) continue;
                    var leaf=foot.offset(dx,floor+h-foot.getY(),dz);
                    if(clear(level,leaf)) set(level,leaf,leaves);
                }
            }
        }
        var mark=offset(x,z,eyeFloor,ahead,side,8,0);
        var witness=mark.atY(Math.min(eyeFloor+5,Math.max(min,ground(level,mark.getX(),mark.getZ()))));
        set(level,witness,Blocks.MOSSY_COBBLESTONE);
        return new Shot("forest", "Natural seed with a grounded moss-surfaced clearing and irregular woodland canopy",
            x+.5,eyeFloor+1.18,z+.5,yaw(ahead),8,3300,false,witness,Blocks.MOSSY_COBBLESTONE);
    }

    private static Shot shore(ServerLevel level) {
        BlockPos biome = locate(level, b -> b.is(BiomeTags.IS_BEACH));
        int sea = level.getSeaLevel();
        Choice best = null;
        for (int z = biome.getZ() - 28; z <= biome.getZ() + 28; z += 7) {
            for (int x = biome.getX() - 28; x <= biome.getX() + 28; x += 7) {
                if (!water(level, new BlockPos(x, sea - 1, z))) continue;
                for (Direction ahead : Direction.Plane.HORIZONTAL) {
                    var side = ahead.getClockWise();
                    int score = 0, pool = 0;
                    for (int depth : new int[]{4, 9, 15, 23, 35, 55}) {
                        for (int lateral : new int[]{-10, -5, 0, 5, 10}) {
                            var at = offset(x,z,sea - 1,ahead,side,depth,lateral);
                            if (water(level, at)) {
                                if (depth < 26) { score += 4; pool++; }
                                else score++;
                            } else if (depth >= 35) {
                                int height = height(level, Heightmap.Types.WORLD_SURFACE, at.getX(), at.getZ());
                                if (height > sea + 3 && height < sea + 30) score += 4;
                            }
                        }
                    }
                    if (pool < 12) continue;
                    if (best == null || score > best.score) best = new Choice(x,z,sea,ahead,score);
                }
            }
        }
        if (best == null) throw new AssertionError("No sufficiently broad natural water in bounded beach region");
        var side = best.ahead.getClockWise();
        // Boat channel with an old cross-water timber bridge. Both colors and
        // water occur on both sides of the comparison center line.
        for (int lateral=-6;lateral<=6;lateral++) {
            for (int depth=18;depth<=20;depth++) {
                set(level, offset(best.x,best.z,sea+1,best.ahead,side,depth,lateral),
                    (lateral % 4 == 0) ? Blocks.SPRUCE_PLANKS : Blocks.DARK_OAK_PLANKS);
            }
        }
        for (int lateral : new int[]{-6,-3,3,6}) {
            for (int depth : new int[]{18,20}) {
                int top = Math.abs(lateral) == 3 ? sea+5 : sea+3;
                for (int y=sea-6;y<=top;y++) {
                    set(level, offset(best.x,best.z,y,best.ahead,side,depth,lateral), Blocks.STRIPPED_SPRUCE_LOG);
                }
            }
        }
        for (int lateral=-4;lateral<=4;lateral++) {
            int height = sea+5 + (4-Math.abs(lateral))/2;
            set(level, offset(best.x,best.z,height,best.ahead,side,18,lateral), Blocks.DARK_OAK_PLANKS);
            set(level, offset(best.x,best.z,height,best.ahead,side,20,lateral), Blocks.DARK_OAK_PLANKS);
        }
        for (int sign : new int[]{-1,1}) {
            set(level, offset(best.x,best.z,sea+3,best.ahead,side,19,sign*4), Blocks.SHROOMLIGHT);
            set(level, offset(best.x,best.z,sea+2,best.ahead,side,19,sign*6), Blocks.SEA_LANTERN);
        }
        var witness = offset(best.x,best.z,sea+1,best.ahead,side,19,0);
        return new Shot("shore", "Broad naturally generated water and a centered timber bridge with repeated lights",
            best.x+.5,sea+2.6,best.z+.5,yaw(best.ahead), 4, 9900,false,witness,Blocks.SPRUCE_PLANKS);
    }

    // A biome lookup finds coordinates but does not load their terrain.
    // Level.getHeight returns min-Y for an absent chunk, not sampled terrain.
    static int height(ServerLevel level, Heightmap.Types type,int x,int z) {
        return level.getChunk(x>>4,z>>4).getHeight(type,x&15,z&15)+1;
    }

    static int ground(ServerLevel level, int x, int z) {
        int max = height(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        for (int y=max;y>=max-20;y--) {
            var state=level.getBlockState(new BlockPos(x,y,z));
            if (state.is(BlockTags.DIRT) || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(Blocks.SAND) || state.is(Blocks.GRAVEL) || state.is(Blocks.MUD)) return y;
        }
        return max;
    }

    static boolean clear(ServerLevel level, BlockPos pos) {
        var state=level.getBlockState(pos);
        return state.getCollisionShape(level,pos).isEmpty() && level.getFluidState(pos).isEmpty();
    }

    static boolean water(ServerLevel level, BlockPos pos) {
        return height(level, Heightmap.Types.WORLD_SURFACE, pos.getX(), pos.getZ()) <= pos.getY()+2
            && level.getFluidState(pos).is(FluidTags.WATER);
    }

    static BlockPos offset(int x, int z, int y, Direction forward, Direction side, int d, int s) {
        return new BlockPos(x+d*forward.getStepX()+s*side.getStepX(), y,
                            z+d*forward.getStepZ()+s*side.getStepZ());
    }

    static void set(ServerLevel level, BlockPos pos, Block block) {
        level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_ALL);
    }

    static float yaw(Direction direction) {
        return (float)Math.toDegrees(Math.atan2(-direction.getStepX(), direction.getStepZ()));
    }
}
