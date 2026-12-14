import math
import statistics as stats


def metrics(ns):
    ms = sorted(x / 1e6 for x in ns)
    n = len(ms)
    if not n or ms[0] <= 0 or not math.isfinite(ms[-1]):
        raise ValueError("Invalid frame interval")

    def low(fraction):
        return 1000 / stats.mean(ms[-math.ceil(n * fraction):])

    return dict(frames=n, fps=1000 / stats.mean(ms),
                median_fps=stats.median(1000 / x for x in ms),
                low1=low(.01), low01=low(.001), mean_ms=stats.mean(ms),
                max_ms=ms[-1], **{f"p{p}_ms": ms[math.ceil(n*p/100)-1]
                                 for p in (50, 95, 99, 99.9)},
                **{f"over_{t}": sum(x > t for x in ms) for t in (33.3, 50, 100)})

