package io.github.padpin;

/** Vibration lengths for the strength slider (shared by the app preview and the helper). */
final class HapticTiming {

    private HapticTiming() {}

    /** 10 % -> 30 ms, 70 % -> 90 ms, 100 % -> 120 ms. */
    static int digitMs(int pct) {
        int p = Math.max(10, Math.min(100, pct));
        return 30 + (p - 10);
    }

    static int clearMs(int digitMs) {
        return Math.round(digitMs * 0.6f);
    }

    static int submitMs(int digitMs) {
        return Math.round(digitMs * 2.2f);
    }
}
