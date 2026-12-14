package io.github.beykusy.testlab;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;
import static net.minecraft.world.level.block.Blocks.*;
import static java.lang.Math.*;

/** Physical set: one block is one metre. West-facing camera in chunk (0,0). */
final class Wild {
    private final ServerLevel level;
    private Wild(ServerLevel level) { this.level=level; }
    private BlockPos pos(int d,int s,int y) { return new BlockPos(15-d,y,8+s); }
    private void put(int d,int s,int y,Block b) {
        level.setBlock(pos(d,s,y),b.defaultBlockState(),Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }
    private static double hash(int x,int y) {
        int n=x*871993+y*93761;
        n=(n^(n>>>16))*0x45d9f3b;
        return ((n^(n>>>16)) & 65535)/65536.;
    }
    private static double ripple(double d,double s) {
        return .52*sin(.32*d+.19*s)+.39*cos(.21*d-.46*s)+.26*sin(.76*d+.71*s)+.18*cos(.6*d-.84*s);
    }
    private static double cone(double d,double s,double x,double z,double h,double r) {
        return h*max(0,1-hypot(d-x,s-z)/r);
    }
    private int bank(int d,int s) {
        double shift=4*sin(d*.094)+3*cos(.33*d)+1.8*ripple(d,s);
        double rim=abs(s-shift)-13-.11*d;
        double h=57+max(0,rim)*.85+1.6*ripple(.54*d,.61*s);
        h+=cone(d,s,21,11,14,9)+cone(d,s,38,-16,20,13)+cone(d,s,5,-4,12,6);
        h+=cone(d,s,59,23,25,19)+cone(d,s,82,-23,29,25);
        h+=cone(d,s,129,34,46,43)+cone(d,s,157,-28,53,43)+cone(d,s,198,16,30,39);
        return (int)floor(h+min(4,max(0,(h-61)*.16))*ripple(d,s));
    }
    private void pine(int d,int s,int y,int h) {
        for(int k=1;k<=h;k++) put(d,s,y+k,SPRUCE_LOG);
        for(int k=3;k<=h+1;k++) {
            double r=(h+2-k)*.28+.3+(k%2==0?.4:-.27);
            for(int a=-3;a<=3;a++) for(int b=-3;b<=3;b++) {
                if((k<=h&&a==0&&b==0)||hypot(a,b)>r) continue;
                put(d+a,s+b,y+k,SPRUCE_LEAVES);
            }
        }
    }
    private void blossom(int d,int s,int y,int dir) {
        for(int h=1;h<=8;h++) put(d,s,y+h,CHERRY_LOG);
        for(int j=-1;j<=1;j++) {
            for(int k=0;k<=4;k++) {
                put(d+j*k,s+dir*k,y+4+k,CHERRY_LOG);
                put(d+j*k,s+dir*k,y+5+k,CHERRY_LOG);
            }
            for(int a=-4;a<=4;a++) for(int b=-4;b<=4;b++) for(int c=-2;c<=2;c++)
                if(a*a+b*b+c*c*3<12+5*hash(a+j,b+c)) put(d+j*4+a,s+dir*(j==0?1:4)+b,y+9+c+(j==0?2:0),CHERRY_LEAVES);
        }
    }
    private ShowcaseLayout.Shot inlet() {
        // Keep vanilla seeded terrain beyond the scalloped cut and the far ridge.
        for(int d=-4;d<=233;d++) {
            int side=min(79,20+max(0,d)/2);
            for(int s=-side;s<=side;s++) {
                int top=bank(d,s);
                int old=ShowcaseLayout.height(level,Heightmap.Types.WORLD_SURFACE,15-d,8+s);
                for(int y=min(old-1,top-3);y<=max(max(old,top),62);y++) {
                    Block mat=y>top?(y<=62?WATER:AIR):y<top-2?STONE:y<61?GRAVEL:y<=63?SAND:
                        (y>98+ripple(d,s)*4?SNOW_BLOCK:y>82+4*ripple(d,s)?STONE:y==top?GRASS_BLOCK:DIRT);
                    put(d,s,y,mat);
                }
            }
        }
        for(int d=20;d<210;d+=3) for(int s=-58;s<=58;s+=3) {
            int h=bank(d,s);
            if(abs(s)>15+d/2||h<64||h>83||hash(d,s)>.29)continue;
            pine(d,s,h,5+(int)(7*hash(s,d)));
        }
        blossom(21,11,bank(21,11),-1);
        blossom(37,-16,bank(37,-16),1);
        blossom(6,-4,bank(6,-4),-1);
        put(157,-28,90,STONE); // Subsurface streaming witness in the western summit.
        // Vermilion sea gate, weathered stone foundations, gold crest.
        for(int side:new int[]{-1,1}) {
            for(int y=54;y<=73;y++)for(int x=0;x<=1;x++)for(int j=0;j<=1;j++)
                put(35+x,side*(5+j),y,y<64?POLISHED_BLACKSTONE:RED_CONCRETE);
            for(int j=0;j<=1;j++) put(35+j,side*7,68,SHROOMLIGHT);
            for(int k=-1;k<=1;k++)for(int j=4;j<=7;j++)put(35+k,side*j,73,POLISHED_BLACKSTONE);
        }
        for(int s=-10;s<=10;s++) {
            int h=74+(abs(s)>=8?1:0);
            for(int k=-1;k<=1;k++)put(35+k,s,h,POLISHED_BLACKSTONE);
            put(35,s,h-1,RED_CONCRETE);
            if(abs(s)<=8)put(35,s,69,RED_CONCRETE);
            if(abs(s)<=1)for(int y=70;y<=72;y++)put(35,s,y,POLISHED_BLACKSTONE);
        }
        put(34,0,71,GOLD_BLOCK);
        return new ShowcaseLayout.Shot("sunset","Tidal gate and layered alpine inlet",14,67,10,90,0,12020,false,pos(34,0,71),GOLD_BLOCK);
    }

    private ShowcaseLayout.Shot grotto() {
        // Interlocking mineral chambers, winding waterline, irregular ribs and dripstone teeth.
        for(int d=-6;d<=81;d++)for(int s=-24;s<=24;s++) {
            double q=ripple(d,s),center=2*sin(d*.16);
            double radius=10+3*sin(.19*d)+2*cos(d*.38)+q+min(5,d*.12);
            double side=abs(s-center)/radius;
            int floor=(int)floor(-24+8*side*side+q+2*sin(.19*d+s*.31)
                +cone(d,s,16,-6,7,5)+cone(d,s,31,4,8,7)+cone(d,s,52,-3,8,9));
            int roof=(int)floor(-5-11*side*side+q*2+3*sin(.32*d)
                -cone(d,s,19,6,9,5)-cone(d,s,41,-5,9,4));
            if(roof<floor-2||side>1.45)continue;
            for(int y=floor-3;y<=roof+3;y++) {
                double r=hash(d+y,s-y);
                boolean solid=y<=floor||y>=roof||d>77;
                Block mat=solid?(r<.2?TUFF:r>.87?COBBLED_DEEPSLATE:DEEPSLATE):(y<=-21?WATER:AIR);
                if(y==floor&&y>=-20&&q>-.65)mat=MOSS_BLOCK;
                if(y==floor+1&&y>=-19&&q>.25&&r>.66)mat=FERN;
                if(y==roof-1&&roof>floor+7&&r<.11)mat=HANGING_ROOTS;
                if(y==roof&&r<.016)mat=SHROOMLIGHT;
                put(d,s,y,mat);
            }
        }
        for(int[] core:new int[][]{{12,-5,-19},{18,6,-18},{29,-5,-18},{38,3,-17},{51,-4,-16},{61,4,-18}}) {
            int d=core[0],s=core[1],h=core[2];
            for(int a=-3;a<=3;a++)for(int b=-3;b<=3;b++){
                int top=h-(int)(1.8*hypot(a,b)+2*hash(s+b,d+a));
                if(a==0&&b==0)top=h;
                for(int y=-25;y<=top;y++)put(d+a,s+b,y,y==top?(a==0&&b==0?
                    (s>0?SHROOMLIGHT:SEA_LANTERN):hash(a,b)>.48?AMETHYST_BLOCK:MOSS_BLOCK):DEEPSLATE);
            }
        }
        put(31,2,-18,SEA_LANTERN);
        for(int y=-23;y<-18;y++)put(31,2,y,AMETHYST_BLOCK);
        return new ShowcaseLayout.Shot("cave","Mineral pools under hanging roots",14,-19,8,90,0,6700,false,pos(31,2,-18),SEA_LANTERN);
    }
    static ShowcaseLayout.Shot build(ServerLevel level,String id) {
        var set=new Wild(level);
        return id.equals("sunset")?set.inlet():set.grotto();
    }
}