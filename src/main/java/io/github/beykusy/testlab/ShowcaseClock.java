package io.github.beykusy.testlab;

import net.fabricmc.loader.api.FabricLoader;

// Client-thread only. Iris normally reads a monotonic wall clock even in a frozen
// world. Slow CPU frames therefore advance clouds and wind by minutes per pair.
public final class ShowcaseClock {
    private static final long STEP_NS=16_000_000L;
    private static boolean active;
    private static int calls;
    private static long firstRender;

    private ShowcaseClock() {}

    public static long frameStart(long wallNanos) {
        return active ? STEP_NS*calls++ : wallNanos;
    }

    static void start() {
        var iris=FabricLoader.getInstance().getModContainer("iris").orElseThrow();
        if (!"true".equals(System.getenv("GITHUB_ACTIONS")) || !Boolean.getBoolean("testlab.showcase")
                || !"noise".equals(System.getProperty("testlab.variant"))
                || !"1.12.3+mc26.3".equals(iris.getMetadata().getVersion().getFriendlyString()))
            throw new AssertionError("Fixed animation clock requires hosted 26.3 / Iris 1.12.3 showcase");
        reset();
        calls=0;
        firstRender=SceneCapture.observedFrameCount();
        active=true;
    }

    static void stop() {
        if (active) {
            active=false;
            reset(); // do not mix the next real timestamp into the fixture timeline
        }
    }

    private static void reset() {
        try {
            Class<?> type=Class.forName("net.irisshaders.iris.uniforms.SystemTimeUniforms");
            for (String name : new String[]{"TIMER","COUNTER"}) {
                Object source=type.getField(name).get(null);
                source.getClass().getMethod("reset").invoke(source);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Pinned Iris clock reset unavailable",e);
        }
    }

    record Phase(int frames,float seconds,float delta) {}

    static Phase sample() {
        try {
            Class<?> type=Class.forName("net.irisshaders.iris.uniforms.SystemTimeUniforms");
            Object timer=type.getField("TIMER").get(null);
            Object counter=type.getField("COUNTER").get(null);
            int index=(int)counter.getClass().getMethod("getAsInt").invoke(counter);
            float seconds=(float)timer.getClass().getMethod("getFrameTimeCounter").invoke(timer);
            float dt=(float)timer.getClass().getMethod("getLastFrameTime").invoke(timer);
            long rendered=SceneCapture.observedFrameCount()-firstRender;
            if (!active || calls<48 || calls!=rendered || index!=calls
                    || dt!=0.016f || !Float.isFinite(seconds) || Math.abs(seconds-(calls-1)*0.016f)>0.0001f)
                throw new AssertionError("Iris clock mismatch: calls="+calls+" renders="+rendered
                    +" frame="+index+" seconds="+seconds+" dt="+dt);
            return new Phase(index,seconds,dt);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Pinned Iris uniform suppliers unavailable",e);
        }
    }
}
