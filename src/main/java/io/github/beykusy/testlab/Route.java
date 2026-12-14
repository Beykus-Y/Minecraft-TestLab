package io.github.beykusy.testlab;

/** Pure wall-time trajectory, expressed relative to the fixture pose. */
record Route(double x, double y, double z, float yaw, float pitch) {
    static Route at(double seconds, boolean gameplay, float initialYaw) {
        double heading = Math.toRadians(initialYaw);
        double forward = gameplay ? 4.3 * seconds : .75 * Math.sin(.42 * seconds);
        double side = (gameplay ? 2 : .35) * Math.sin(.65 * seconds);
        double lift = gameplay ? Math.min(3, seconds) : .15 * Math.sin(.8 * seconds);
        return new Route(side * Math.cos(heading) - forward * Math.sin(heading), lift,
                side * Math.sin(heading) + forward * Math.cos(heading),
                (float)(25 * Math.sin(.35 * seconds)), (float)(3 * Math.sin(.5 * seconds)));
    }
}
