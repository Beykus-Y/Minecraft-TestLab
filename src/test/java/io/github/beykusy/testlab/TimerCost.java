package io.github.beykusy.testlab;

import java.util.Arrays;
import java.util.Locale;

/** Local timer + array store cost only. No generated data is sent to the report. */
public final class TimerCost {
    public static void main(String[] args) {
        long[] stamps = new long[100000];
        double[] trials = new double[21];
        for (int j=-10; j<trials.length; ++j) {
            long start = System.nanoTime();
            for (int i=0; i<stamps.length; ++i) stamps[i] = System.nanoTime();
            long elapsed = System.nanoTime()-start;
            if (j>=0) trials[j]=elapsed/(double)stamps.length;
            for (int i=1; i<stamps.length; ++i) {
                if (stamps[i]<stamps[i-1]) throw new AssertionError("Clock regression");
            }
        }
        Arrays.sort(trials);
        System.out.printf(Locale.ROOT,"nanoTime + array store median %.2f ns/op%n",trials[10]);
    }
}
