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
        // Earlier native capture established this mountain ridge, not just its tag.
        // A far natural target must be visible along the view ray; no flat deck.
        record Panorama(Axis camera, BlockPos far, int slopeScore) {}
        Panorama best=null;
        for (int x : new int[]{-696,-688,-680,-672,-664}) {
            for (int z : new int[]{536,544,552,560,568}) {
                int height=ground(level,x,z);
                if(height<91 || !dryTop(level,new BlockPos(x,height,z))) continue;
                for (Direction forward: Direction.Plane.HORIZONTAL) {
                    var axis=new Axis(x,height,z,forward);
                    for(int depth:new int[]{79,96,112}) {
                        var target=axis.at(depth,0,height);
                        int top=ground(level,target.getX(),target.getZ());
                        int drop=height-top;
                        if(top<level.getSeaLevel()-1 || drop<16 || drop>57) continue;
                        var mark=target.atY(top+1);
                        if(!dryTop(level,mark.below())) continue;
                        double cameraY=height+3.35, targetY=top+1.5;
                        boolean seesFar=true;
                        int layers=0, flankScore=0;
                        for(int d:new int[]{4,8,14,24,37,52,68}) {
                            double ray=cameraY+(targetY-cameraY)*d/depth;
                            var p=axis.at(d,0,height);
                            if(height(level,Heightmap.Types.WORLD_SURFACE,p.getX(),p.getZ())>ray) {
                                seesFar=false;
                                break;
                            }
                            int floor=ground(level,p.getX(),p.getZ());
                            if(floor<height-4 && floor>top+1) layers++;
                            if(d>=14) for(int s:new int[]{-12,12}) {
                                var flank=axis.at(d,s,height);
                                int h=ground(level,flank.getX(),flank.getZ());
                                if(h<height-3) flankScore+=Math.min(height-h,40);
                            }
                        }
                        if(!seesFar||layers<2) continue;
                        int score=depth+drop*3+layers*16+flankScore;
                        if(best==null||score>best.slopeScore) best=new Panorama(axis,mark,score);
                    }
                }
            }
        }
        if(best==null) throw new AssertionError("No unobstructed 79–112-block natural valley ray around proven ridge");
        Axis at=best.camera;
        set(level,best.far,Blocks.MOSSY_COBBLESTONE_WALL);
        int dx=best.far.getX()-at.x,dz=best.far.getZ()-at.z;
        double distance=Math.hypot(dx,dz);
        float pitch=(float)Math.max(17,Math.min(31,
            Math.toDegrees(Math.atan2(at.y+3.35-best.far.getY()-.5,distance))+9));
        System.out.printf(java.util.Locale.ROOT,
            "TESTLAB_PANORAMA_RAY=%.1f blocks facing=%s elevation_delta=%.1f target=%s%n",
            distance,at.forward,at.y+3.35-best.far.getY(),best.far);
        return new Shot("vista","Native valley tiers and a documented far cairn viewed down from the natural mountain edge",
            at.x+.5,at.y+1.73,at.z+.5,yaw(at.forward),pitch,3800,false,best.far,Blocks.MOSSY_COBBLESTONE_WALL);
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
