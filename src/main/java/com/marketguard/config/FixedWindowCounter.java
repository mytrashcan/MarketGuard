package com.marketguard.config;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded per-key fixed one-minute-window counters.
 *
 * <p>State is kept in a per-key locked ConcurrentHashMap (no global lock). When the map exceeds
 * its cap, entries from previous windows are purged first so that active clients are not evicted
 * mid-window by floods of one-shot clients; only if a single window genuinely exceeds the cap are
 * arbitrary entries dropped.
 */
final class FixedWindowCounter {

    private final int maxTrackedKeys;
    private final Map<String, Window> windows = new ConcurrentHashMap<>(128);

    FixedWindowCounter(int maxTrackedKeys) {
        this.maxTrackedKeys = maxTrackedKeys;
    }

    /** Counts one event and reports whether it stayed within {@code limit} for this window. */
    boolean tryAcquire(String key, long minute, int limit) {
        boolean[] allowed = {false};
        windows.compute(key, (ignored, window) -> {
            if (window == null || window.minute != minute) {
                allowed[0] = true;
                return new Window(minute, 1);
            }
            if (window.count >= limit) {
                return window;
            }
            window.count++;
            allowed[0] = true;
            return window;
        });
        evictIfOverflowing(minute);
        return allowed[0];
    }

    /** Whether {@code key} has already recorded {@code limit} events in this window. */
    boolean isAtLimit(String key, long minute, int limit) {
        boolean[] limited = {false};
        windows.computeIfPresent(key, (ignored, window) -> {
            limited[0] = window.minute == minute && window.count >= limit;
            return window;
        });
        return limited[0];
    }

    /** Records one event for {@code key} in this window. */
    void record(String key, long minute) {
        windows.compute(key, (ignored, window) -> {
            if (window == null || window.minute != minute) {
                return new Window(minute, 1);
            }
            window.count++;
            return window;
        });
        evictIfOverflowing(minute);
    }

    private void evictIfOverflowing(long currentMinute) {
        if (windows.size() <= maxTrackedKeys) {
            return;
        }
        windows.values().removeIf(window -> window.minute < currentMinute);
        while (windows.size() > maxTrackedKeys) {
            Iterator<String> iterator = windows.keySet().iterator();
            if (!iterator.hasNext()) {
                break;
            }
            iterator.next();
            iterator.remove();
        }
    }

    private static final class Window {
        private final long minute;
        private int count;

        private Window(long minute, int count) {
            this.minute = minute;
            this.count = count;
        }
    }
}
