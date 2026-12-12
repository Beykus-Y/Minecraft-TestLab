package io.github.beykusy.testlab;

import java.util.List;
import java.util.Locale;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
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

    private record Choice(int x, int z, Direction ahead) {}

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

    private static Shot forest(ServerLevel level) {
        // Exact dry pose from independently matched native 484d285d receipts.
        int x=111,z=92,raw=ground(level,x,z),eyeFloor=62;
        Direction ahead=Direction.EAST,side=ahead.getClockWise();
        if(raw!=eyeFloor || !dryTop(level,new BlockPos(x,eyeFloor,z)))
            throw new AssertionError("Pinned woodland footing does not match the observed seed");
        System.out.printf("TESTLAB_TERRAIN=forest anchor=%d,%d natural_floor=%d floor=%d sea=%d%n",
            x,z,raw,eyeFloor,level.getSeaLevel());
        // Authored small clearing tied to the natural biome. Keep surrounding terrain,
        // slope and trees rather than putting the route on an elevated flat fixture.
        int previous=eyeFloor;
        for(int d=-4;d<=39;d++) {
            int bend=(int)Math.round(1.9*Math.sin(d/13.0));
            BlockPos center=offset(x,z,eyeFloor,ahead,side,d,bend);
            int centerFloor=ground(level,center.getX(),center.getZ());
            int grade=d<3?eyeFloor:Math.max(previous-1,Math.min(previous+1,centerFloor));
            previous=grade;
            for(int s=-3;s<=3;s++) {
                if (Math.abs(s)>1 && d>5) continue;
                BlockPos at=offset(x,z,eyeFloor,ahead,side,d,bend+s);
                int local=ground(level,at.getX(),at.getZ());
                if(!dryTop(level,at.atY(local))) continue; // never manufacture a causeway over water
                int floor=d<=26&&Math.abs(s)<=1?Math.max(local-2,Math.min(local+1,grade)):local;
                if(floor>local) set(level,at.atY(local),Blocks.DIRT);
                set(level,at.atY(floor),Math.abs(s)>2?Blocks.GRASS_BLOCK:
                    (Math.floorMod(d*5+s*7,9)<3?Blocks.MOSSY_COBBLESTONE:
                    d%7==0?Blocks.PODZOL:Blocks.COARSE_DIRT));
                for(int y=floor+1;y<=floor+(d<18?5:3);y++) set(level,at.atY(y),Blocks.AIR);
            }
        }
        // Irregular rooted clumps supplement native growth; every place and
        // canopy shape is produced from world blocks, not composed image pixels.
        int[][] trees={{8,-5,10},{9,6,11},{12,-6,12},{16,7,9},{19,-6,9},{23,8,11},
                       {26,-9,11},{29,6,12},{32,-8,13},{34,12,9},{39,-6,9},{42,8,13}};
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
        // Prune low foliage in the camera corridor, leaving higher irregular canopies
        // and the side trunks. This removes the opaque foreground leaf slab.
        for(int d=-1;d<=26;d++) {
            int width=d<=11?6:d<=19?4:2;
            for(int across=-width;across<=width;across++) {
                var cell=offset(x,z,eyeFloor,ahead,side,d,across);
                for(int y=eyeFloor+1;y<=eyeFloor+(d<=11?8:6);y++) {
                    if(level.getBlockState(cell.atY(y)).is(BlockTags.LEAVES)) set(level,cell.atY(y),Blocks.AIR);
                }
            }
        }
        var mark=offset(x,z,eyeFloor,ahead,side,10,0);
        var witness=mark.atY(ground(level,mark.getX(),mark.getZ()));
        if(!dryTop(level,witness)) throw new AssertionError("Dry route witness is unexpectedly submerged");
        set(level,witness,Blocks.MOSSY_COBBLESTONE);
        return new Shot("forest", "Natural seed with a grounded moss-surfaced clearing and irregular woodland canopy",
            x+.5,eyeFloor+1.84,z+.5,yaw(ahead),7.5f,3300,false,witness,Blocks.MOSSY_COBBLESTONE);
    }

    private static Shot shore(ServerLevel level, String id) {
        int sea=level.getSeaLevel();
        if(sea!=63) throw new AssertionError("Pinned shore sea level changed");
        // Exact observed native camera stations, not a render-lane-dependent ranking.
        Choice best=switch(id) {
            case "shore" -> new Choice(14,39,Direction.EAST);
            case "storm" -> new Choice(28,53,Direction.NORTH);
            case "sunset" -> new Choice(28,25,Direction.WEST);
            default -> throw new IllegalArgumentException(id);
        };
        var cameraSide=best.ahead.getClockWise();
        if(!water(level,new BlockPos(best.x,sea-1,best.z)))
            throw new AssertionError("Missing pinned water at camera "+id);
        int waterSamples=0;
        for(int d : new int[]{5,9,13}) for(int across : new int[]{-4,0,4}) {
            if(water(level,offset(best.x,best.z,sea-1,best.ahead,cameraSide,d,across))) waterSamples++;
        }
        if(waterSamples<7) throw new AssertionError("Pinned water footprint drifted "+id+" samples="+waterSamples);
        var side = best.ahead.getClockWise();
        // Boat channel with an old cross-water timber bridge. Both colors and
        // water occur on both sides of the comparison center line.
        // Explicit deck spans, while piles meet each site's native surveyed bed.
        int left=-21,right=21;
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
        // Tie the stepped canopy back to its columns; no suspended central cap.
        for(int across=-3;across<=3;across++)
            set(level,offset(best.x,best.z,sea+6,best.ahead,side,19,across),Blocks.DARK_OAK_PLANKS);
        set(level,offset(best.x,best.z,sea+7,best.ahead,side,19,0),Blocks.STRIPPED_SPRUCE_LOG);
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
