package com.controltv.remote

import com.controltv.remote.data.Quality
import com.controltv.remote.data.Quality.*
import com.controltv.remote.link.PhoneLink
import com.controltv.remote.scrcpy.AdaptiveQuality
import org.junit.Assert.*
import org.junit.Test

class AdaptiveQualityTest {
    private var now = 1_000_000L

    /** Plays 30 frames a second, each [lag] ms late, until a change is asked for. Returns it and how long it took. */
    private fun AdaptiveQuality.play(seconds: Int, lag: (Long) -> Long): Pair<Quality?, Long> {
        val start = now
        while (now - start < seconds * 1000) {
            now += 33
            onFrame(now * 1000, now + 5_000 + lag(now - start))?.let { return it to now - start }
        }
        return null to now - start
    }

    @Test fun staysSharpOnAGoodNetwork() {
        val a = AdaptiveQuality(HIGH, HIGH)
        assertNull(a.play(120) { it % 60 }.first)
    }

    @Test fun stepsDownWhenFramesPileUp() {
        val (to, after) = AdaptiveQuality(HIGH, HIGH).play(30) { it / 5 }
        assertEquals(BALANCED, to)
        assertTrue("took $after ms", after < 5000)
    }

    @Test fun goesStraightToTheBottomWhenTheNetworkCollapses() =
        assertEquals(SAVER, AdaptiveQuality(HIGH, HIGH).play(30) { if (it < 3000) 0 else 2500 }.first)

    @Test fun aShortHiccupChangesNothing() =
        assertNull(AdaptiveQuality(HIGH, HIGH).play(60) { if (it in 10_000..10_900) 700 else 20 }.first)

    @Test fun climbsAgainButLearnsFromFailure() {
        val a = AdaptiveQuality(SAVER, HIGH)
        val (up, first) = a.play(60) { 20 }
        assertEquals(BALANCED, up)
        a.onChanged(BALANCED)
        assertEquals(SAVER, a.play(20) { it / 4 }.first)
        a.onChanged(SAVER)
        val (again, second) = a.play(120) { 20 }
        assertEquals(BALANCED, again)
        assertTrue("$first then $second", second > first * 1.7)
    }

    @Test fun mobileDataHasALowerCeiling() {
        val a = AdaptiveQuality(HIGH, HIGH)
        assertEquals(BALANCED, a.limit(BALANCED))
        a.onChanged(BALANCED)
        assertNull(a.limit(BALANCED))
        assertNull(a.play(120) { 10 }.first)
        a.limit(HIGH)
        assertEquals(HIGH, a.play(60) { 10 }.first)
    }

    @Test fun sharpensAStillPicture() {
        val a = AdaptiveQuality(SAVER, HIGH)
        a.play(1) { 10 }
        val changes = (1..6).mapNotNull { now += 4000; a.onQuiet(now, 40) }
        assertEquals(BALANCED, changes.first())
        a.onChanged(BALANCED)
        assertNull(AdaptiveQuality(HIGH, HIGH).onQuiet(now + 60_000, 40))
    }

    @Test fun aBlockedNetworkIsNotAStillPicture() {
        val a = AdaptiveQuality(SAVER, HIGH)
        a.play(1) { 10 }
        now += 4000; assertNull(a.onQuiet(now, 180))
        repeat(10) { now += 4000; assertNull(a.onQuiet(now, 900)) }
        val changes = (1..6).mapNotNull { now += 4000; a.onQuiet(now, 200) }
        assertEquals(BALANCED, changes.first())
    }

    @Test fun startsLightAndWaitsLongerAfterGettingStuck() {
        val first = AdaptiveQuality(SAVER, HIGH).play(60) { 20 }.second
        val a = AdaptiveQuality(HIGH, HIGH)
        a.play(5) { 20 }
        assertEquals(SAVER, a.onStuck())
        val (up, second) = a.play(120) { 20 }
        assertEquals(BALANCED, up)
        assertTrue("$first then $second", second > first * 1.7)
    }

    @Test fun onlyOurOwnCodesAreRead() {
        assertNull(PhoneLink.idFromCode("https://example.com/" + "a".repeat(64)))
        assertNull(PhoneLink.idFromCode("controltv://tv/short"))
    }
}
