package io.github.beykusy.testlab;

public final class RouteTest {
    public static void main(String[] args) {
        for (boolean game : new boolean[]{true, false}) {
            Route[] samples = new Route[61];
            for (int fps : new int[]{24, 60, 144}) {
                for (int frame=0; frame<=60*fps; frame++) {
                    Route actual = Route.at(frame/(double)fps, game, -90);
                    if (frame % fps != 0) continue;
                    int i=frame/fps;
                    if (fps == 24) samples[i]=actual;
                    if (!samples[i].equals(actual)) throw new AssertionError(i);
                }
            }
            if (samples[0].equals(samples[1])) throw new AssertionError("Static path");
        }
    }
}
