package com.openstation.launcher.design.focus

import org.junit.Assert.assertEquals
import org.junit.Test

/** AC-109/AC-113: при ANIMATOR_DURATION_SCALE = 0 длительности равны 0. */
class MotionTest {
    @Test fun scaleZeroDisablesAllDurations() {
        assertEquals(0, Motion.durationMs(Motion.FocusMs, 0f))
        assertEquals(0, Motion.durationMs(Motion.TransitionMs, 0f))
    }

    @Test fun normalScaleKeepsMockupDurations() {
        assertEquals(200, Motion.durationMs(Motion.FocusMs, 1f))
        assertEquals(150, Motion.durationMs(Motion.TransitionMs, 1f))
        assertEquals(200, Motion.durationMs(Motion.FocusMs, 0.5f))
    }

    @Test fun easingMatchesCubicBezierEndpoints() {
        assertEquals(0f, Motion.Easing.transform(0f), 0.001f)
        assertEquals(1f, Motion.Easing.transform(1f), 0.001f)
        // Кривая .23,1,.32,1 быстро стартует: в середине времени прогресс заметно больше 0,5.
        assert(Motion.Easing.transform(0.5f) > 0.8f)
    }
}
