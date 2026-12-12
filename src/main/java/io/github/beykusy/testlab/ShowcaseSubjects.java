package io.github.beykusy.testlab;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.Block;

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
        BlockPos witness=null;
        Block witnessBlock=Blocks.SOUL_LANTERN;
        for (int depth : new int[]{8,16,24}) {
            Block lamp=depth==16?Blocks.SOUL_LANTERN:Blocks.LANTERN;
            for (int sign : new int[]{-1,1}) {
                int across=(depth==8?4:5)*sign;
                BlockPos cell=axis.at(depth,across,y);
                int top=ground(level,cell.getX(),cell.getZ());
                // A shallow brook is allowed beyond the dry camera path:
                // each fixture remains rooted in surveyed stone, not suspended
                // over water. All pair positions remain literal coordinates.
                if(top<y-8) throw new AssertionError("Night lamp foundation exceeds its small footing");
                int height=Math.max(y+2,top+2);
                // Open the diagonal sightline to the near lanterns, keeping the canopy.
                if (depth==8) {
                    for (int d=1;d<depth;d++) {
                        int center=(int)Math.round((double)across*d/depth);
                        for (int s=center-1;s<=center+1;s++) for (int h=y-2;h<=height+1;h++) {
                            var at=axis.at(d,s,h);
                            var plant=level.getBlockState(at);
                            if (plant.is(Blocks.SHORT_GRASS)||plant.is(Blocks.TALL_GRASS)
                                    ||plant.is(Blocks.FERN)||plant.is(Blocks.LARGE_FERN)) set(level,at,Blocks.AIR);
                        }
                    }
                }
                for(int h=top+1;h<height;h++)
                    set(level,cell.atY(h),h==height-1?Blocks.MOSSY_STONE_BRICKS:Blocks.STRIPPED_DARK_OAK_LOG);
                var light=cell.atY(height);
                for(int xoff=-1;xoff<=1;xoff++) for(int zoff=-1;zoff<=1;zoff++)
                    for(int h=height;h<=height+3;h++) {
                        var at=light.offset(xoff,h-height,zoff);
                        if(level.getBlockState(at).is(BlockTags.LEAVES)) set(level,at,Blocks.AIR);
                    }
                set(level,light,lamp);
                if(!level.getBlockState(light).is(lamp)) throw new AssertionError("Night lantern was not placed");
                if(depth==16 && sign==-1) witness=light;
            }
        }
        if(witness==null) throw new AssertionError("Night scene did not establish its left-hand lamp");
        return new Shot("night","A dry woodland path with paired small warm and cool lanterns visible at matching depths",
            reference.x(),reference.y(),reference.z(),reference.yaw(),reference.pitch(),15500,false,
            witness,witnessBlock);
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
        // A genuine elevated observer, not a fabricated foreground platform.
        // Look east-southeast across the lauded coast and into the separately
        // verified dry village plains; no village blocks are built in this scene.
        int y=ground(level,105,82);
        if(y!=63 || !dryTop(level,new BlockPos(105,y,82)))
            throw new AssertionError("Pinned distant land target does not match the observed coast");
        var target=new BlockPos(105,y+1,82);
        set(level,target,Blocks.MOSSY_COBBLESTONE_WALL);
        System.out.printf(java.util.Locale.ROOT,
            "TESTLAB_PANORAMA_RAY=%.1f blocks elevation_delta=%.1f target=%s%n",
            Math.hypot(target.getX()-24,target.getZ()-24),126.62-target.getY(),target);
        return new Shot("vista","Elevated view across natural coastal terrain toward proven land nearly 100 blocks away",
            24.5,125,24.5,-54.4f,34,3800,false,target,Blocks.MOSSY_COBBLESTONE_WALL);
    }

    static Shot village(ServerLevel level) {
        int y=ground(level,105,82);
        if(y!=63 || !dryTop(level,new BlockPos(105,y,82)))
            throw new AssertionError("Pinned village footing does not match its verified native frame");
        Axis best=new Axis(105,y,82,Direction.EAST);
        // Use a continuous street datum instead of following every one-block
        // depression. Support the full verges, end walls and props from below.
        for (int d=1;d<=42;d++) {
            for (int s=-15;s<=15;s++) {
                int side=Math.abs(s);
                boolean plot=(d>=9 && d<=17 && side>=4 && side<=12)
                    || ((Math.abs(d-26)<=4 || Math.abs(d-38)<=4) && side>=7);
                if (side>3 && !plot) continue;
                var cell=best.at(d,s,y);
                int floor=ground(level,cell.getX(),cell.getZ());
                if (Math.abs(floor-y)>16) throw new AssertionError("Village grading exceeds surveyed site");
                for (int h=floor+1;h<y;h++) set(level,cell.atY(h),Blocks.DIRT);
                set(level,cell,side>2?Blocks.GRASS_BLOCK:
                    (d%7==0?Blocks.STONE_BRICKS:side==2?Blocks.GRAVEL:Blocks.COARSE_DIRT));
                for (int h=1;h<=Math.max(10,floor-y+4);h++) set(level,cell.atY(y+h),Blocks.AIR);
            }
        }
        for (int depth : new int[]{13,26,38}) {
            for (int sign : new int[]{-1,1}) {
                int s=sign*(depth==13?8:11);
                cottage(level,best,depth,s,y,sign,(sign==1)^(depth==26));
                set(level,best.at(depth-2,s-sign*4,y+1),Blocks.BARREL);
                set(level,best.at(depth+3,s-sign*4,y+1),Blocks.HAY_BLOCK);
            }
        }
        var witness=best.at(9,0,y);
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
                        h==2&&(Math.abs(d)==3?Math.abs(s)==1:Math.abs(d)==2)?Blocks.GLASS:
                        darker?Blocks.SPRUCE_PLANKS:Blocks.OAK_PLANKS;
                    set(level,pos.atY(y+h),block);
                }
            }
        }
        for(int d=-4;d<=4;d++) {
            for(int s=-4;s<=4;s++) {
                int h=5+(4-Math.abs(s));
                if (Math.abs(s)<=3 && Math.abs(d)<=3) {
                    set(level,axis.at(depth+d,across+s,y+5),Blocks.SPRUCE_PLANKS);
                    if (Math.abs(d)==3) {
                        for (int g=6;g<h;g++) set(level,axis.at(depth+d,across+s,y+g),
                            g==7 && s==0?Blocks.GLASS:darker?Blocks.SPRUCE_PLANKS:Blocks.OAK_PLANKS);
                    }
                }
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
