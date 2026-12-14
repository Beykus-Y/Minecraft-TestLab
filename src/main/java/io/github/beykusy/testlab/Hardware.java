package io.github.beykusy.testlab;

import java.nio.file.*;
import java.io.IOException;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import static org.lwjgl.sdl.SDLVideo.*;

public final class Hardware {
    public static final boolean ENABLED=Boolean.getBoolean("lab.enabled");
    static String get(String key){return System.getProperty("lab."+key);}
    static int option(String key,int fallback){return ENABLED?Integer.getInteger("lab."+key,fallback):fallback;}
    static void check(boolean ok,String message){if(!ok) throw new IllegalStateException(message);}
    static void device(Minecraft c){
        var d=RenderSystem.getDevice().getDeviceInfo();
        String info=d.backendName()+" / "+d.name()+" / "+d.driverInfo();
        System.out.println("LAB_GPU="+info+" Java "+System.getProperty("java.version"));
        check(d.backendName().equalsIgnoreCase(get("api")) && d.name().contains("RX 5600 XT")
            && !info.toLowerCase().matches(".*(mesa|llvmpipe|lavapipe|swiftshader).*"),info);
        c.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
        c.options.enableVsync().set(false);
        c.options.framerateLimit().set(260);
        SDL_SetWindowSize(c.getWindow().handle(),option("width",0),option("height",0));
        SDL_RestoreWindow(c.getWindow().handle());
        SDL_ShowWindow(c.getWindow().handle());
        SDL_RaiseWindow(c.getWindow().handle());
    }
    static void shader(){
        String k=get("kind");
        var loader=FabricLoader.getInstance();
        boolean pack=k.equals("pack"), iris=pack||k.equals("iris-off");
        check(loader.isModLoaded("iris")==iris && loader.isModLoaded("sodium")!=k.equals("vanilla"),"Wrong renderer");
        if(!iris)return;
        try{
            var api=Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            var impl=Class.forName("net.irisshaders.iris.Iris");
            check(api.getMethod("isShaderPackInUse").invoke(api.getMethod("getInstance").invoke(null)).equals(pack)
                && Boolean.FALSE.equals(impl.getMethod("isFallback").invoke(null)),"Iris inactive/fallback");
            if(pack){
                check("lab.zip".equals(impl.getMethod("getCurrentPackName").invoke(null)),"Wrong pack");
                Object p=((java.util.Optional<?>)impl.getMethod("getCurrentPack").invoke(null)).orElseThrow();
                String profile=p.getClass().getMethod("getProfileInfo").invoke(p).toString();
                System.out.println("LAB_PROFILE="+profile);
                if(!get("preset").equals("default"))
                    check(profile.equals("Profile: "+get("preset")+" (+0 options changed by user)"),profile);
            }
        }catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
    }
    private static volatile long[] times;
    private static long loadStart, pipelineStart;
    public static void beginLoad() {
        check(times==null,"Shader reload during measurement");
        loadStart=System.nanoTime();
    }
    public static void endLoad() {
        System.out.println("LAB_LOAD_MS="+(System.nanoTime()-loadStart)/1e6);
    }
    public static void beginPipeline() {
        check(times==null,"Pipeline rebuild during measurement");
        pipelineStart=System.nanoTime();
    }
    public static void endPipeline() {
        System.out.println("LAB_PIPELINE_MS="+(System.nanoTime()-pipelineStart)/1e6);
    }
    private static int count;
    private static long start;
    private static ShowcaseLayout.Shot route;
    private static boolean moving, gameplay;
    static void validate(Minecraft c){
        var w=c.getWindow();
        var size=w.queryFramebufferSize();
        System.out.println("LAB_FRAMEBUFFER="+size+" flags="+SDL_GetWindowFlags(w.handle()));
        var target=c.gameRenderer.mainRenderTarget();
        check(target.width==size.width() && target.height==size.height(),"Render target mismatch");
        check(size.width()==option("width",0)&&size.height()==option("height",0)
            && w.getWidth()==size.width() && w.getHeight()==size.height()
            && !c.options.enableVsync().get() && c.options.framerateLimit().get()==260,"Framebuffer or FPS options mismatch");
    }
    public static void frame(Minecraft c){
        if(!ENABLED || times==null)return;
        long now=System.nanoTime();
        check(c.getFramerateLimitTracker().getFramerateLimit()>=260,"Active FPS limit");
        check(c.gui.screen()==null && c.level!=null,"Menu or world change");
        long flags=SDL_GetWindowFlags(c.getWindow().handle());
        check((flags & (SDL_WINDOW_MINIMIZED|SDL_WINDOW_HIDDEN|SDL_WINDOW_INPUT_FOCUS))==SDL_WINDOW_INPUT_FOCUS,"Lost window focus");
        times[count++]=now;
        if(moving){
            double t=(now-start)*1e-9;
            Route delta=Route.at(t,gameplay,route.yaw());
            c.player.snapTo(route.x()+delta.x(),route.y()+delta.y(),route.z()+delta.z(),
                route.yaw()+delta.yaw(),route.pitch()+delta.pitch());
            c.player.setOldPosAndRot();
        }
    }
    static void run(ClientGameTestContext test,ShowcaseLayout.Shot shot,Runnable verify)throws IOException{
        var root=FabricLoader.getInstance().getGameDir();
        test.runOnClient(c->{SDL_RestoreWindow(c.getWindow().handle()); SDL_RaiseWindow(c.getWindow().handle()); validate(c);shader();});
        System.out.println("LAB_STARTUP_MS="+java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime());
        System.out.println("LAB_LIMIT=unlimited");
        long warm=System.nanoTime();
        test.waitFor(c->System.nanoTime()-warm>=option("warm",30)*1000000000L,1000000);
        test.waitFor(c->c.levelRenderer.hasRenderedAllSections(),900);
        test.runOnClient(c->{
            verify.run();
            validate(c);
            route=shot;
            gameplay=get("mode").equals("gameplay");
            moving=gameplay || get("mode").equals("cinematic");
            count=0;
            times=new long[option("seconds",60)*10000+10];
            System.out.println("LAB_BEGIN="+System.currentTimeMillis());
            start=System.nanoTime();
        });
        test.waitFor(c->count>1 && times[count-1]-times[0]>=option("seconds",60)*1000000000L,2000000);
        long[][] completed=new long[1][];
        test.runOnClient(c->{
            completed[0]=times;
            times=null;
            System.out.println("LAB_END="+System.currentTimeMillis());
            validate(c);
            shader();
            if(!moving)verify.run();
            else {
                c.player.snapTo(shot.x(),shot.y(),shot.z(),shot.yaw(),shot.pitch());
                c.player.setOldPosAndRot();
            }
            moving=false;
        });
        long[] samples=completed[0];
        StringBuilder csv=new StringBuilder("elapsed_ns,frame_ns\n");
        for(int i=1;i<count;i++)csv.append(samples[i]-samples[0]).append(',').append(samples[i]-samples[i-1]).append('\n');
        Files.writeString(root.resolve("frames.csv"),csv);
        if(Boolean.parseBoolean(get("capture"))){
            test.getInput().lookAt(shot.yaw(),shot.pitch());
            test.waitFor(c->c.levelRenderer.hasRenderedAllSections(),900);
            test.runOnClient(c->verify.run());
            test.takeScreenshot(TestScreenshotOptions.of("scene").disableCounterPrefix()
                .withSize(option("width",0),option("height",0)).withDestinationDir(root));
        }
    }
}

