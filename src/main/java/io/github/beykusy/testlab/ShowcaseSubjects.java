package io.github.beykusy.testlab;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;

import static io.github.beykusy.testlab.ShowcaseLayout.*;

final class ShowcaseSubjects {
    private record Axis(int x, int y, int z, Direction forward) {
        BlockPos at(int depth,int across,int height) {
            return offset(x,z,height,forward,forward.getClockWise(),depth,across);
        }
    }

    static Shot night(ServerLevel level, Shot reference) {
        Direction forward=Direction.fromYRot(reference.yaw());
        int x=(int)Math.floor(reference.x()), z=(int)Math.floor(reference.z()),
            y=(int)Math.floor(reference.y());
        Axis axis=new Axis(x,y,z,forward);
        for (int depth : new int[]{7,13,22,32}) {
            for (int sign : new int[]{-1,1}) {
                int across=(depth % 2 == 0 ? 6 : 4)*sign;
                BlockPos cell=axis.at(depth,across,y);
                int top=ground(level,cell.getX(),cell.getZ());
                if (Math.abs(top-y)>7) continue;
                set(level,cell.atY(top),Blocks.MOSSY_STONE_BRICKS);
                for (int dy=1;dy<=3;dy++) set(level,cell.atY(top+dy),Blocks.STRIPPED_DARK_OAK_LOG);
                set(level,cell.atY(top+4),depth%2==0?Blocks.SEA_LANTERN:Blocks.SHROOMLIGHT);
                set(level,cell.atY(top+5),Blocks.DARK_OAK_SLAB);
            }
        }
        return new Shot("night","A natural woodland footpath with repeated warm and cool wayfinding lamps on both sides",
            reference.x(),reference.y(),reference.z(),reference.yaw(),5,15500,false,
            reference.witness(),reference.block());
    }

    static Shot cave(ServerLevel level) {
        // Carve an original irregular passage inside natural stone, not an
        // aerial plate or a loaded/shared save. Geometry is identical per variant.
        Axis axis=new Axis(9,-17,9,Direction.SOUTH);
        for (int d=-4;d<=46;d++) {
            double bend=2.2*Math.sin((d+2)*.16);
            double broad=.3+3.1*Math.pow(Math.sin(Math.max(0,d)*.078),2);
            for (int s=-13;s<=13;s++) {
                for (int h=-3;h<=13;h++) {
                    var p=axis.at(d,s,axis.y+h);
                    long hash=mix(d,s,h);
                    double radius=4.8+broad;
                    double height=4.9+broad*.72;
                    double ellipse=Math.pow((s-bend)/radius,2)+Math.pow((h-4.1)/height,2);
                    if (h>=0 && ellipse<.92+Math.floorMod(hash,21)*.007 && d>=-2 && d<=44) {
                        set(level,p,Blocks.CAVE_AIR);
                    } else if (ellipse<1.48 || h<=0) {
                        var stone=Math.floorMod(hash,17);
                        set(level,p,stone<3?Blocks.TUFF:stone==3?Blocks.CALCITE:
                            stone<10?Blocks.DEEPSLATE:Blocks.COBBLED_DEEPSLATE);
                    }
                }
            }
        }
        // Repeat illuminants and rock shapes at successive depths; each half
        // contains the same colors but never copies any pixels.
        int y=axis.y;
        for (int depth : new int[]{5,12,23,36}) {
            for (int sign : new int[]{-1,1}) {
                int s=(depth%2==0?4:3)*sign;
                for (int h=0;h<3;h++)
                    set(level,axis.at(depth,s,y+h),h==2?Blocks.TUFF:Blocks.DEEPSLATE_BRICKS);
                set(level,axis.at(depth,s,y+3),depth%2==0?Blocks.SEA_LANTERN:Blocks.SHROOMLIGHT);
                for (int h=7;h<=9;h++) set(level,axis.at(depth+1,s,y+h),Blocks.DRIPSTONE_BLOCK);
                level.setBlock(axis.at(depth+1,s,y+6),Blocks.POINTED_DRIPSTONE.defaultBlockState()
                    .setValue(BlockStateProperties.VERTICAL_DIRECTION,Direction.DOWN),3);
            }
        }
        var witness=axis.at(18,0,y);
        set(level,witness,Blocks.GOLD_BLOCK);
        return new Shot("cave","Curving deepslate cavern with depth-layered stone ribs and repeated warm and cool lamps",
            axis.x+.5,y+.7,axis.z+.5,0,2,6700,false,witness,Blocks.GOLD_BLOCK);
    }

    static Shot vista(ServerLevel level) {
        var match=level.findClosestBiome3d(b->b.is(BiomeTags.IS_MOUNTAIN),
            new BlockPos(0,104,0),3072,32,12);
        if (match==null) throw new AssertionError("Natural mountain vista not found");
        BlockPos center=match.getFirst();
        Axis best=null; int bestScore=Integer.MIN_VALUE;
        for (int x=center.getX()-24;x<=center.getX()+24;x+=8) {
            for (int z=center.getZ()-24;z<=center.getZ()+24;z+=8) {
                int height=height(level, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x,z);
                if (height<90) continue;
                for (Direction forward: Direction.Plane.HORIZONTAL) {
                    Axis axis=new Axis(x,height,z,forward);
                    int score=0, unobstructed=0;
                    for (int d : new int[]{5,13,24,44,72}) {
                        for (int s : new int[]{-10,0,10}) {
                            var p=axis.at(d,s,height);
                            int drop=height-height(level, Heightmap.Types.WORLD_SURFACE, p.getX(),p.getZ());
                            if (drop>5) { score+=Math.min(drop,40); unobstructed++; }
                            if (d<24 && drop<0) score+=drop*5;
                        }
                    }
                    if (unobstructed>=10 && score>bestScore) { best=axis;bestScore=score; }
                }
            }
        }
        if (best==null) throw new AssertionError("Unobstructed mountain ledge not found near natural peak");
        int y=best.y;
        for (int d=-1;d<=5;d++) {
            for (int s=-5;s<=5;s++) {
                if (d>=4 && Math.abs(s)>=4) continue;
                set(level,best.at(d,s,y),d%3==0?Blocks.SPRUCE_PLANKS:Blocks.MOSSY_STONE_BRICKS);
                for (int dy=1;dy<=3;dy++) set(level,best.at(d,s,y+dy),Blocks.AIR);
            }
        }
        for (int s : new int[]{-4,-3,3,4}) {
            set(level,best.at(4,s,y+1),Blocks.SPRUCE_FENCE);
            set(level,best.at(5,s,y+1),Blocks.MOSSY_COBBLESTONE_WALL);
        }
        var witness=best.at(4,0,y);
        return new Shot("vista","Native mountain valley at distance from a low stone and timber observation ledge",
            best.x+.5,y+1.25,best.z+.5,yaw(best.forward),15,3800,false,witness,Blocks.MOSSY_STONE_BRICKS);
    }

    static Shot village(ServerLevel level) {
        var match=level.findClosestBiome3d(b->b.is(BiomeTags.HAS_VILLAGE_PLAINS),
            new BlockPos(0,68,0),3072,32,20);
        if (match==null) throw new AssertionError("Natural plains for village fixture not found");
        var p=match.getFirst();
        Axis best=null; int bestScore=Integer.MAX_VALUE;
        for (int x=p.getX()-18;x<=p.getX()+18;x+=9) {
            for (int z=p.getZ()-18;z<=p.getZ()+18;z+=9) {
                int y=ground(level,x,z);
                if (y<level.getSeaLevel()) continue;
                for (Direction ahead:Direction.Plane.HORIZONTAL) {
                    Axis a=new Axis(x,y,z,ahead); int score=0;
                    for (int d : new int[]{4,12,23,33}) {
                        for (int s : new int[]{-12,0,12}) {
                            var test=a.at(d,s,y);
                            score+=Math.abs(ground(level,test.getX(),test.getZ())-y);
                            if (water(level,test.atY(level.getSeaLevel()-1))) score+=30;
                        }
                    }
                    if (score<bestScore) { bestScore=score;best=a; }
                }
            }
        }
        if (best==null || bestScore>72) throw new AssertionError("No buildable non-floating village path");
        int y=best.y;
        for (int d=1;d<=40;d++) {
            for (int s=-2;s<=2;s++) {
                var cell=best.at(d,s,y);
                int floor=ground(level,cell.getX(),cell.getZ());
                set(level,cell.atY(floor),d%7==0?Blocks.STONE_BRICKS:Blocks.COARSE_DIRT);
                for (int h=1;h<=4;h++) set(level,cell.atY(floor+h),Blocks.AIR);
            }
        }
        for (int depth : new int[]{13,26,38}) {
            for (int sign : new int[]{-1,1}) {
                int s=sign*(depth==13?8:11);
                BlockPos base=best.at(depth,s,y);
                int floor=ground(level,base.getX(),base.getZ());
                cottage(level,best,depth,s,floor,sign,depth%2==0);
                set(level,best.at(depth,s-sign*4,floor+1),Blocks.BARREL);
                set(level,best.at(depth+3,s-sign*4,floor+1),Blocks.HAY_BLOCK);
            }
        }
        var witness=best.at(9,0,y);
        witness=witness.atY(ground(level,witness.getX(),witness.getZ()));
        set(level,witness,Blocks.POLISHED_ANDESITE);
        return new Shot("village","An original timber village lane with roofs, windows and everyday objects at three depths",
            best.x+.5,y+1.35,best.z+.5,yaw(best.forward),5,5100,false,witness,Blocks.POLISHED_ANDESITE);
    }

    private static void cottage(ServerLevel level,Axis axis,int depth,int across,int y,int sign,boolean darker) {
        for (int d=-3;d<=3;d++) {
            for (int s=-3;s<=3;s++) {
                var pos=axis.at(depth+d,across+s,y);
                int ground=ground(level,pos.getX(),pos.getZ());
                for(int h=Math.min(y,ground);h<=y;h++) set(level,pos.atY(h),Blocks.COBBLESTONE);
                for(int h=1;h<=4;h++) {
                    boolean wall=Math.abs(d)==3||Math.abs(s)==3;
                    boolean corner=Math.abs(d)==3&&Math.abs(s)==3;
                    var block=corner?Blocks.STRIPPED_SPRUCE_LOG:!wall?Blocks.AIR:
                        (s==-sign*3&&d==0&&h<=2)?Blocks.AIR:
                        h==2&&(d%2!=0||s%2!=0)?Blocks.GLASS:
                        darker?Blocks.SPRUCE_PLANKS:Blocks.OAK_PLANKS;
                    set(level,pos.atY(y+h),block);
                }
            }
        }
        for(int d=-4;d<=4;d++) {
            for(int s=-4;s<=4;s++) {
                int h=5+(4-Math.abs(s));
                if(s==0) {
                    set(level,axis.at(depth+d,across,y+h),darker?Blocks.DARK_OAK_SLAB:Blocks.SPRUCE_SLAB);
                } else {
                    Direction ridge=axis.forward.getClockWise();
                    if (s>0) ridge=ridge.getOpposite();
                    level.setBlock(axis.at(depth+d,across+s,y+h),
                        (darker?Blocks.DARK_OAK_STAIRS:Blocks.SPRUCE_STAIRS).defaultBlockState()
                            .setValue(StairBlock.FACING,ridge),3);
                }
            }
        }
        set(level,axis.at(depth,across-sign*3,y+3),Blocks.SHROOMLIGHT);
    }

    private static long mix(int x,int y,int z) {
        long k=(x*73856093L)^(y*19349663L)^(z*83492791L);
        return (k^(k>>>13))*0x5DEECE66DL;
    }
}
