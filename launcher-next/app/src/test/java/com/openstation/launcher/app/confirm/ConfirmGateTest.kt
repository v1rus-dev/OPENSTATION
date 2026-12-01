package com.openstation.launcher.app.confirm

import com.openstation.launcher.app.nav.Layer
import com.openstation.launcher.app.nav.Screen
import com.openstation.launcher.app.nav.ScreenStack
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-145 (D-02, D-03): «подтверждено» только по действию пользователя; Back, «Отмена», тайм-аут 30 с → «отменено»; демон не вызывается. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConfirmGateTest {
    private val stack = ScreenStack()
    private val gate = ConfirmGate(stack)
    private val spec = ConfirmDialogPolicy.spec("post_apps_uninstall", mapOf("name" to "Фото"))

    /** Операция за диалогом: демон вызывается только после [ConfirmResult.Confirmed]. */
    private suspend fun guarded(daemon: CountingDaemon, s: DialogSpec = ConfirmDialogPolicy.spec("post_misc_dismiss")): ConfirmResult {
        val r = gate.confirm(s)
        if (r is ConfirmResult.Confirmed) daemon.client.miscDismiss()
        return r
    }

    private fun hasDialog() = stack.state.value.layers.any { it == Layer.Dialog(ConfirmGate.LAYER_ID) }

    @Test fun showsLayerAndPendingSpecUntilAnswered() = runTest {
        val r = async { gate.confirm(spec) }
        runCurrent()
        assertTrue(hasDialog()); assertEquals(spec, gate.pending.value?.spec)
        assertFalse(r.isCompleted)
        gate.respond(true)
        assertEquals(ConfirmResult.Confirmed(false), r.await())
        assertFalse(hasDialog()); assertNull(gate.pending.value)
    }

    @Test fun cancelButtonGivesCancelled() = runTest {
        val r = async { gate.confirm(spec) }
        runCurrent(); gate.respond(false)
        assertEquals(ConfirmResult.Cancelled, r.await())
        assertFalse(hasDialog())
    }

    @Test fun backGivesCancelledAndDaemonIsNotCalled() = runTest {
        CountingDaemon().use { d ->
            val r = async { guarded(d) }
            runCurrent()
            stack.back()
            assertEquals(ConfirmResult.Cancelled, r.await())
            assertEquals(0, d.requests)
            assertNull(gate.pending.value)
        }
    }

    @Test fun timeoutAfter30sIsCancelledAndDaemonIsNotCalled() = runTest {
        CountingDaemon().use { d ->
            val r = async { guarded(d) }
            runCurrent()
            advanceTimeBy(29_999); runCurrent()
            assertFalse("до 30 с диалог ещё ждёт", r.isCompleted); assertTrue(hasDialog())
            advanceTimeBy(1); runCurrent()
            assertEquals(ConfirmResult.Cancelled, r.await())
            assertFalse(hasDialog()); assertEquals(0, d.requests)
        }
    }

    @Test fun daemonIsCalledOnlyAfterUserConfirms() = runTest {
        CountingDaemon().use { d ->
            val r = async { guarded(d) }
            runCurrent()
            assertEquals("до ответа вызовов нет", 0, d.requests)
            gate.respond(true)
            assertTrue(r.await() is ConfirmResult.Confirmed)
            assertEquals(1, d.requests)
        }
    }

    @Test fun secondDialogWhileOpenIsCancelledImmediately() = runTest {
        val first = async { gate.confirm(spec) }
        runCurrent()
        assertEquals(ConfirmResult.Cancelled, gate.confirm(spec))
        assertNotNull(gate.pending.value)
        gate.respond(true); assertTrue(first.await() is ConfirmResult.Confirmed)
    }

    @Test fun homeClosesLayerAsCancel() = runTest {
        stack.push(Screen.APPS)
        val r = async { gate.confirm(spec) }
        runCurrent(); stack.home()
        assertEquals(ConfirmResult.Cancelled, r.await())
    }

    // --- AC-147: последовательность шагов misc ---

    private suspend fun TestScope.runSteps(vararg answers: Boolean, steps: List<DialogSpec>): ConfirmResult {
        val r = async { gate.confirmAll(steps) }
        for (a in answers) { runCurrent(); gate.respond(a) }
        runCurrent()
        return r.await()
    }

    @Test fun matchingRevisionNeedsOneHoldAndNoOverride() = runTest {
        val res = runSteps(true, steps = ConfirmDialogPolicy.miscFlashSteps("00053", MiscChip.UNISOC))
        assertEquals(ConfirmResult.Confirmed(overrideMismatch = false), res)
    }

    @Test fun mismatchNeedsSecondHoldAndSetsOverrideOnlyAfterIt() = runTest {
        val steps = ConfirmDialogPolicy.miscFlashSteps("00053", MiscChip.INTEL)
        val r = async { gate.confirmAll(steps) }
        runCurrent(); assertEquals(steps[0], gate.pending.value?.spec)
        gate.respond(true); runCurrent()
        assertFalse("после первого удержания результата ещё нет", r.isCompleted)
        assertEquals(steps[1], gate.pending.value?.spec)
        gate.respond(true)
        assertEquals(ConfirmResult.Confirmed(overrideMismatch = true), r.await())
    }

    @Test fun cancelOnWarningStepCancelsEverything() = runTest {
        val res = runSteps(true, false, steps = ConfirmDialogPolicy.miscFlashSteps("00053", MiscChip.INTEL))
        assertEquals(ConfirmResult.Cancelled, res)
    }

    @Test fun cancelOnFirstStepSkipsWarning() = runTest {
        val res = runSteps(false, steps = ConfirmDialogPolicy.miscFlashSteps("00053", MiscChip.INTEL))
        assertEquals(ConfirmResult.Cancelled, res)
        assertNull(gate.pending.value)
    }
}
