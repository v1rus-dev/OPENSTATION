package com.openstation.launcher.app.confirm

import com.openstation.launcher.R
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-145 / платформенный AC-48: ключи политики = route_id с local_admin=true; у каждого заголовок и параметры тела. */
class ConfirmDialogPolicyTest {
    private fun policyFile(): File {
        System.getProperty("openstation.routePolicy")?.let { File(it).takeIf(File::isFile)?.let { f -> return f } }
        return generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .map { File(it, "docs/api/legacy-route-policy.json") }.first { it.isFile }
    }

    private val localAdminRoutes: Set<String> by lazy {
        val json = JSONObject(policyFile().readText())
        json.keys().asSequence().filter { json.getJSONObject(it).optBoolean("local_admin") }.toSet()
    }

    @Test fun policyKeysEqualLocalAdminRoutes() {
        assertTrue("в политике маршрутов должны быть local_admin", localAdminRoutes.isNotEmpty())
        assertEquals(localAdminRoutes, ConfirmDialogPolicy.entries.keys)
    }

    @Test fun everyEntryHasTitleAndBodyParams() {
        ConfirmDialogPolicy.entries.forEach { (route, e) ->
            assertTrue("$route: заголовок", e.title != 0)
            assertTrue("$route: параметры тела", e.params.isNotEmpty())
            val spec = ConfirmDialogPolicy.spec(route, mapOf("key" to "k", "value" to "v"))
            assertEquals(route, spec.id)
            assertEquals(e.params.size, spec.params.size)
        }
    }

    @Test fun onlyMiscFlashUsesHold() {
        val holds = ConfirmDialogPolicy.entries.filterValues { it.kind == DialogKind.HOLD }.keys
        assertEquals(setOf("post_misc_flash"), holds)
    }

    @Test fun specCarriesArgsAndPlaceholderForMissing() {
        val s = ConfirmDialogPolicy.spec("post_apps_uninstall", mapOf("name" to "Фото"))
        assertEquals(listOf<Any>("Фото"), s.params.first().value.args)
        val missing = ConfirmDialogPolicy.spec("post_apps_uninstall")
        assertEquals(listOf<Any>("—"), missing.params.first().value.args)
    }

    @Test fun unknownRouteIsRejected() {
        val r = runCatching { ConfirmDialogPolicy.spec("get_status") }
        assertTrue(r.isFailure)
    }

    @Test fun localActionsAreNormalDialogs() {
        listOf(ConfirmDialogPolicy.forgetRemote, ConfirmDialogPolicy.exitYandexMusic).forEach {
            assertEquals(DialogKind.NORMAL, it.kind)
            assertTrue(it.params.isNotEmpty())
        }
        assertFalse(ConfirmDialogPolicy.entries.containsKey(ConfirmDialogPolicy.LOCAL_FORGET_REMOTE))
        assertFalse(ConfirmDialogPolicy.entries.containsKey(ConfirmDialogPolicy.LOCAL_EXIT_YANDEX_MUSIC))
    }

    // --- AC-147: ремонт misc ---

    @Test fun matchingRevisionIsSingleHoldStep() {
        val steps = ConfirmDialogPolicy.miscFlashSteps("0008_00052", MiscChip.INTEL)
        assertEquals(1, steps.size)
        assertEquals(DialogKind.HOLD, steps.single().kind)
        assertFalse(steps.single().overridesMismatch)
        assertNull(steps.single().message)
    }

    @Test fun realtekAndUnisocExpect00053() {
        assertEquals(1, ConfirmDialogPolicy.miscFlashSteps("00053", MiscChip.REALTEK).size)
        assertEquals(1, ConfirmDialogPolicy.miscFlashSteps("00053", MiscChip.UNISOC).size)
        assertEquals("0008_00052", MiscChip.INTEL.revision)
    }

    @Test fun mismatchAddsSecondHoldStepWithWarning() {
        val steps = ConfirmDialogPolicy.miscFlashSteps("00053", MiscChip.INTEL)
        assertEquals(2, steps.size)
        assertFalse(steps[0].overridesMismatch)
        val warn = steps[1]
        assertEquals(DialogKind.HOLD, warn.kind)
        assertTrue(warn.overridesMismatch)
        assertEquals(R.string.confirm_misc_mismatch, warn.message!!.res)
        assertEquals(listOf<Any>("00053", StrRes(R.string.chip_intel)), warn.message!!.args)
    }

    @Test fun unknownChipAlwaysWarns() {
        val steps = ConfirmDialogPolicy.miscFlashSteps("00053", null)
        assertEquals(2, steps.size)
        assertNotNull(steps[1].message)
        assertEquals(StrRes(R.string.chip_unknown), steps[1].message!!.args[1])
    }
}
