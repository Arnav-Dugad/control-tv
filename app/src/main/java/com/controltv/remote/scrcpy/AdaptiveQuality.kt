package com.controltv.remote.scrcpy

import com.controltv.remote.data.Quality

/**
 * Picks the sharpest picture the network can carry right now. Frames carry the TV's own time stamp, so when they
 * arrive ever later than the quickest one did, more is being sent than the network can take.
 */
class AdaptiveQuality(start: Quality, best: Quality) {
    var level = minOf(start, best); private set
    var best = best; private set

    private var quickest = Long.MAX_VALUE
    private var windowStart = 0L
    private var windowMin = Long.MAX_VALUE
    private var windowMax = 0L
    private var late = 0
    private var goodMs = 0L
    private var holdMs = FIRST_HOLD_MS
    private var raisedAt = Long.MIN_VALUE / 2
    private var lastFrame = 0L
    private var lastQuiet = 0L
    private var quickestTrip = Long.MAX_VALUE

    /** Returns the level to change to, or null to stay. Feed it every frame of the current level. */
    @Synchronized fun onFrame(ptsUs: Long, nowMs: Long): Quality? {
        lastFrame = nowMs
        val travel = nowMs - ptsUs / 1000
        quickest = minOf(quickest, travel)
        val lag = travel - quickest
        if (windowMin == Long.MAX_VALUE) windowStart = nowMs
        windowMin = minOf(windowMin, lag)
        windowMax = maxOf(windowMax, lag)
        if (nowMs - windowStart < WINDOW_MS) return null
        val waiting = windowMin
        late = if (waiting > LATE_MS) late + 1 else 0
        goodMs = if (windowMax < GOOD_MS) goodMs + minOf(nowMs - windowStart, 2 * WINDOW_MS) else 0
        windowMin = Long.MAX_VALUE
        windowMax = 0
        return when {
            late >= 2 && level != Quality.SAVER -> {
                // The last step up was too much for this network, so wait longer before trying it again.
                if (nowMs - raisedAt < BLAME_MS) holdMs = minOf(holdMs * 2, MAX_HOLD_MS)
                if (waiting > VERY_LATE_MS) Quality.SAVER else Quality.entries[level.ordinal - 1]
            }
            goodMs >= holdMs && level < best -> Quality.entries[level.ordinal + 1].also { raisedAt = nowMs }
            else -> null
        }
    }

    /**
     * Call now and then. A still screen sends no frames, which makes it the best time to sharpen the picture. A blocked
     * network brings no frames either, but then the trip to the TV and back, [tripMs], takes longer than it did.
     */
    @Synchronized fun onQuiet(nowMs: Long, tripMs: Long?): Quality? {
        val quiet = nowMs - maxOf(lastFrame, lastQuiet)
        lastQuiet = nowMs
        if (tripMs != null) {
            quickestTrip = minOf(quickestTrip, tripMs)
            if (tripMs - quickestTrip > LATE_MS) { goodMs = 0; return null }
        }
        if (late > 0 || quiet < 2 * WINDOW_MS || level >= best) return null
        goodMs += minOf(quiet, 5 * WINDOW_MS)
        return if (goodMs >= holdMs) Quality.entries[level.ordinal + 1].also { raisedAt = nowMs } else null
    }

    /** The picture got stuck so badly that the TV gave up sending it. Returns the light level to start again with. */
    @Synchronized fun onStuck(): Quality {
        if (level != Quality.SAVER) holdMs = minOf(holdMs * 2, MAX_HOLD_MS)
        onChanged(Quality.SAVER)
        return level
    }

    /** The new level's frames start their own clock. */
    @Synchronized fun onChanged(to: Quality) {
        level = to
        quickest = Long.MAX_VALUE; windowMin = Long.MAX_VALUE; windowMax = 0; late = 0; goodMs = 0
    }

    /** Mobile data gets a lower ceiling than Wi-Fi. Returns the level to drop to if the current one is above it. */
    @Synchronized fun limit(to: Quality): Quality? {
        best = to
        return to.takeIf { level > it }
    }

    private companion object {
        const val WINDOW_MS = 1000L
        const val LATE_MS = 300L
        const val VERY_LATE_MS = 1200L
        const val GOOD_MS = 150L
        const val FIRST_HOLD_MS = 12_000L
        const val BLAME_MS = 120_000L
        const val MAX_HOLD_MS = 300_000L
    }
}
