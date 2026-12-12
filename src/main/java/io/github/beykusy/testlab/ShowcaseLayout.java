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
    static final List<String> IDS = List.of("shore", "forest", "night", "storm", "sunset", "cave", "vista", "village");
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
            case "shore" -> shore(level, "shore");
            case "storm", "sunset" -> shore(level, id);
            case "night" -> ShowcaseSubjects.night(level, forest(level));
            case "cave" -> ShowcaseSubjects.cave(level);
            case "vista" -> ShowcaseSubjects.vista(level);
            case "village" -> ShowcaseSubjects.village(level);
            default -> throw new IllegalArgumentException("Unimplemented showcase scene " + id);
        };
    }

    private static BlockPos locate(ServerLevel level, Predicate<Holder<Biome>> predicate) {
        var match = level.findClosestBiome3d(predicate, new BlockPos(0, 70, 0), 3072, 32, 24);
        if (match == null) throw new AssertionError("Seeded biome not found in the 3072-block search limit");
        return match.getFirst();
    }

    private static Shot forest(ServerLevel level) {
        // The native village receipt proves dry ground on this inland side:
        // x=105,z=82, with dry top blocks at the same elevation as sea level.
        // Look and build in a separate world; no village structures are placed here.
        Choice station=null;
        for (int bx : new int[]{111,119,127,105}) {
            for (int bz : new int[]{73,92,82}) {
                int start=ground(level,bx,bz);
                if(!dryTop(level,new BlockPos(bx,start,bz))) continue;
                for(Direction ahead : new Direction[]{Direction.EAST,Direction.SOUTH,Direction.NORTH}) {
                    var side=ahead.getClockWise();
                    int score=0,wetNear=0;
                    for (int d : new int[]{0,5,10,16,24,32}) {
                        for(int across : new int[]{-5,0,5}) {
                            var p=offset(bx,bz,start,ahead,side,d,across);
                            int top=ground(level,p.getX(),p.getZ());
                            boolean dry=dryTop(level,p.atY(top));
                            if(!dry&&d<=10&&across==0) wetNear++;
                            if(!dry) score-=d<=16?12:4;
                            else {
                                score+=5;
                                int canopy=height(level,Heightmap.Types.WORLD_SURFACE,p.getX(),p.getZ())-top;
                                if(across!=0&&canopy>=4) score+=4;
                            }
                            if(across==0) score-=Math.abs(top-start)*(d<=16?3:1);
                        }
                    }
                    if(wetNear==0&&(station==null||score>station.score))
                        station=new Choice(bx,bz,start,ahead,score);
                }
            }
        }
        if(station==null) throw new AssertionError("The proven inland patch had no dry near-path camera");
        int x=station.x,z=station.z,raw=station.y,eyeFloor=raw;
        Direction ahead=station.ahead,side=ahead.getClockWise();
        System.out.printf("TESTLAB_TERRAIN=forest anchor=%d,%d natural_floor=%d floor=%d sea=%d%n",
            x,z,raw,eyeFloor,level.getSeaLevel());
        // Authored small clearing tied to the natural biome. Keep surrounding terrain,
        // slope and trees rather than putting the route on an elevated flat fixture.
        for(int d=-4;d<=39;d++) {
            int bend=(int)Math.round(3*Math.sin(d/13.0));
            for(int s=-3;s<=3;s++) {
                if (Math.abs(s)>1 && d>5) continue;
                BlockPos at=offset(x,z,eyeFloor,ahead,side,d,bend+s);
                int local=ground(level,at.getX(),at.getZ());
                if(!dryTop(level,at.atY(local))) continue; // never manufacture a causeway over water
                int floor=local;
                set(level,at.atY(floor),Math.abs(s)>2?Blocks.GRASS_BLOCK:
                    (Math.floorMod(d*5+s*7,9)<3?Blocks.MOSSY_COBBLESTONE:
                    d%7==0?Blocks.PODZOL:Blocks.COARSE_DIRT));
                for(int y=floor+1;y<=floor+(d<10?5:3);y++) set(level,at.atY(y),Blocks.AIR);
            }
        }
        // Irregular rooted clumps supplement native growth; every place and
        // canopy shape is produced from world blocks, not composed image pixels.
        int[][] trees={{5,-4,8},{7,5,9},{10,-5,9},{13,5,8},{17,-4,8},{20,8,11},
                       {24,-9,10},{27,6,12},{32,-8,13},{34,12,9},{39,-6,9},{42,8,13}};
        for(int[] tree:trees) {
            BlockPos foot=offset(x,z,eyeFloor,ahead,side,tree[0],tree[1]);
            int floor=ground(level,foot.getX(),foot.getZ());
            if(!dryTop(level,foot.atY(floor))||floor>eyeFloor+12) continue;
            var log=tree[1]%2==0?Blocks.SPRUCE_LOG:Blocks.DARK_OAK_LOG;
            var leaves=tree[1]%2==0?Blocks.SPRUCE_LEAVES:Blocks.DARK_OAK_LEAVES;
            for(int h=1;h<=tree[2];h++) set(level,foot.atY(floor+h),log);
            for(int h=tree[2]-5;h<=tree[2]+1;h++) {
                int radius=h>=tree[2]?1:tree[0]<20?4:(tree[1]%2==0?2:3);
                for(int dx=-radius;dx<=radius;dx++) for(int dz=-radius;dz<=radius;dz++) {
                    if((dx==0&&dz==0&&h<=tree[2])||dx*dx+dz*dz>radius*radius+1) continue;
                    var leaf=foot.offset(dx,floor+h-foot.getY(),dz);
                    if(clear(level,leaf)) set(level,leaf,leaves);
                }
            }
        }
        for (int depth : new int[]{3,6,8,11,14,17,21,24,28}) {
            for(int s : new int[]{-4,-3,4,6}) {
                var cell=offset(x,z,eyeFloor,ahead,side,depth,s);
                int y=ground(level,cell.getX(),cell.getZ());
                if (y>eyeFloor+7 || !dryTop(level,cell.atY(y)) || !clear(level,cell.atY(y+1))) continue;
                var floor=level.getBlockState(cell.atY(y));
                if (floor.is(BlockTags.DIRT))
                    set(level,cell.atY(y+1),Math.floorMod(depth+s,3)==0?Blocks.FERN:Blocks.SHORT_GRASS);
            }
        }
        var mark=offset(x,z,eyeFloor,ahead,side,10,0);
        var witness=mark.atY(ground(level,mark.getX(),mark.getZ()));
        if(!dryTop(level,witness)) throw new AssertionError("Dry route witness is unexpectedly submerged");
        set(level,witness,Blocks.MOSSY_COBBLESTONE);
        return new Shot("forest", "Natural seed with a grounded moss-surfaced clearing and irregular woodland canopy",
            x+.5,eyeFloor+1.24,z+.5,yaw(ahead),5,3300,false,witness,Blocks.MOSSY_COBBLESTONE);
    }

    private static Shot shore(ServerLevel level, String id) {
        BlockPos biome = locate(level, b -> b.is(BiomeTags.IS_BEACH));
        int sea = level.getSeaLevel();
        Choice best = null;
        for (int z = biome.getZ() - 28; z <= biome.getZ() + 28; z += 7) {
            for (int x = biome.getX() - 28; x <= biome.getX() + 28; x += 7) {
                if (!water(level, new BlockPos(x, sea - 1, z))) continue;
                for (Direction ahead : Direction.Plane.HORIZONTAL) {
                    if (id.equals("sunset") && ahead != Direction.WEST) continue;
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
        int left=-6,right=6;
        for(int sign : new int[]{-1,1}) {
            for(int span=7;span<=21;span++) {
                int across=span*sign;
                var cell=offset(best.x,best.z,sea-1,best.ahead,side,19,across);
                if (!water(level,cell) || span==21) {
                    if(sign<0) left=across; else right=across;
                    break;
                }
            }
        }
        for (int lateral=left;lateral<=right;lateral++) {
            for (int depth=18;depth<=20;depth++) {
                set(level, offset(best.x,best.z,sea+1,best.ahead,side,depth,lateral),
                    (lateral % 4 == 0) ? Blocks.SPRUCE_PLANKS : Blocks.DARK_OAK_PLANKS);
            }
        }
        for (int lateral : new int[]{left,-6,-3,3,6,right}) {
            for (int depth : new int[]{18,20}) {
                int top = Math.abs(lateral) == 3 ? sea+5 : sea+3;
                var foot=offset(best.x,best.z,sea-1,best.ahead,side,depth,lateral);
                int bed=Math.min(sea,ground(level,foot.getX(),foot.getZ()));
                for (int y=bed-1;y<=top;y++) {
                    set(level,foot.atY(y),y<sea-1&&lateral%2==0?Blocks.MOSSY_COBBLESTONE:Blocks.STRIPPED_SPRUCE_LOG);
                }
            }
        }
        for (int lateral=-5;lateral<=5;lateral++) {
            int h = sea+5+(5-Math.abs(lateral))/2;
            for(int depth=17;depth<=21;depth++) {
                set(level,offset(best.x,best.z,h,best.ahead,side,depth,lateral),
                    lateral==4&&depth==20?Blocks.SPRUCE_PLANKS:Blocks.DARK_OAK_SLAB);
            }
            if(Math.abs(lateral)==3) {
                for(int depth=18;depth<=20;depth++)
                    set(level,offset(best.x,best.z,h-1,best.ahead,side,depth,lateral),Blocks.DARK_OAK_PLANKS);
            }
        }
        for (int sign : new int[]{-1,1}) {
            set(level, offset(best.x,best.z,sea+3,best.ahead,side,19,sign*4), Blocks.SHROOMLIGHT);
            set(level, offset(best.x,best.z,sea+2,best.ahead,side,19,sign*6), Blocks.SEA_LANTERN);
        }
        var witness = offset(best.x,best.z,sea+1,best.ahead,side,19,0);
        if (id.equals("storm")) {
            for (int sign : new int[]{-1,1}) {
                for (int d : new int[]{7, 28}) {
                    int s=(d<10?5:12)*sign;
                    for (int y=sea-3;y<=sea+2;y++)
                        set(level,offset(best.x,best.z,y,best.ahead,side,d,s),Blocks.MOSSY_STONE_BRICKS);
                    set(level,offset(best.x,best.z,sea+3,best.ahead,side,d,s),Blocks.JACK_O_LANTERN);
                }
            }
        }
        String description=switch(id) {
            case "storm" -> "Storm over a natural shore with foreground stone channel markers and a distant wooded bank";
            case "sunset" -> "West-facing sunset across water with a silhouette bridge and symmetric light landmarks";
            default -> "Broad naturally generated water and a centered timber bridge with repeated lights";
        };
        int time=id.equals("sunset")?12020:id.equals("storm")?6500:9900;
        return new Shot(id,description,best.x+.5,sea+2.6,best.z+.5,yaw(best.ahead),
            id.equals("sunset")?3:12,time,id.equals("storm"),witness,Blocks.SPRUCE_PLANKS);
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

    static boolean dryTop(ServerLevel level,BlockPos g) {
        return !level.getBlockState(g).isAir() && level.getFluidState(g).isEmpty()
            && level.getFluidState(g.above()).isEmpty()
            && level.getFluidState(g.above(2)).isEmpty();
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
