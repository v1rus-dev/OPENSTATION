package com.openstation.launcher.app.apps

import com.openstation.launcher.app.confirm.ConfirmGate
import com.openstation.launcher.app.confirm.CountingDaemon
import com.openstation.launcher.app.nav.ScreenStack
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-111: A-10 («О приложении»), A-11 («Скрыть» + `POST /api/apps/cache`), A-12 (события пакетов), диспетчер, меню, удаление. */
class AppsStateHolderTest {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "apps-io") }
    private val io = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val daemon = CountingDaemon()
    private val source = FakeAppsSource(apps(3))
    private val prefs = MemPrefs()
    private val platform = FakePlatform()
    private val stack = ScreenStack()
    private val gate = ConfirmGate(stack, timeoutMs = 5_000)
    private val repo = AppsRepository(
        scope, io, source, prefs, cacheSync = { daemon.client.appsCache(it) }, launcherPackage = "launcher", eventDebounceMs = 10, now = { 1_000L }, warn = {},
    )
    private val holder = AppsStateHolder(scope, repo, gate, uninstall = { daemon.client.appsUninstall(it) }, platform = platform, io = io)

    @After fun tearDown() { daemon.close(); executor.shutdownNow() }

    private fun content() = (holder.state.value as AppsState.Content).apps
    private fun pkgs() = content().map { it.pkg }
    private fun loaded() = runBlocking { holder.start().join() }
    private fun cachePosts() = daemon.calls.count { it == "POST /api/apps/cache" }

    @Test fun startsInLoadingThenShowsContent() {
        assertEquals(AppsState.Loading, holder.state.value)
        loaded()
        assertEquals(listOf("p1", "p2", "p3"), pkgs())
    }

    @Test fun listIsQueriedOffTheCallerThread() {
        val caller = Thread.currentThread().name
        loaded()
        assertTrue(source.threads.isNotEmpty())
        assertTrue("${source.threads} vs $caller", source.threads.all { it.startsWith("apps-io") && it != caller })
    }

    @Test fun emptyAndErrorStates() {
        source.list = emptyList(); loaded()
        assertEquals(AppsState.Empty, holder.state.value)
        source.fail = true
        runBlocking { holder.retry().join() }
        assertEquals(AppsState.Error, holder.state.value)
        source.fail = false; source.list = apps(1)
        runBlocking { holder.retry().join() }
        assertEquals(listOf("p1"), pkgs())
    }

    @Test fun failedUpdateKeepsShownList() {
        loaded(); source.fail = true
        runBlocking { repo.refresh(showLoading = false).join() }
        assertEquals(3, pkgs().size)
    }

    @Test fun cacheIsPostedAfterRefreshWithAllDiscoveredApps() {
        loaded()
        assertEquals(1, cachePosts())
    }

    // A-11
    @Test fun hideRemovesTileAndPostsCache() {
        loaded()
        runBlocking { holder.onMenuItem(MenuItem.Hide, "p2").join() }
        assertEquals(listOf("p1", "p3"), pkgs())
        assertEquals(setOf("p2"), prefs.hiddenApps)
        assertEquals(2, cachePosts())
    }

    // A-12
    @Test fun packageEventsUpdateTheList() {
        loaded()
        source.list = apps(3) + app("new", "Новое")
        repo.onPackageEvent()
        runBlocking { withTimeout(5_000) { holder.state.first { it is AppsState.Content && "new" in it.apps.map { a -> a.pkg } } } }
        source.list = apps(2)
        repo.onPackageEvent()
        runBlocking { withTimeout(5_000) { holder.state.first { it is AppsState.Content && it.apps.size == 2 } } }
        assertEquals(listOf("p1", "p2"), pkgs())
    }

    @Test fun eventBurstIsDebounced() {
        loaded(); val before = source.threads.size
        repeat(5) { repo.onPackageEvent() }
        Thread.sleep(300)
        assertEquals(before + 1, source.threads.size)
    }

    @Test fun pinTogglesAndFeedsHome() {
        loaded()
        runBlocking { holder.onMenuItem(MenuItem.Pin, "p3").join() }
        assertTrue(content().first { it.pkg == "p3" }.pinned)
        assertEquals("p3", repo.apps.value.first().id)
        assertTrue(repo.apps.value.first().pinned)
        runBlocking { holder.onMenuItem(MenuItem.Pin, "p3").join() }
        assertFalse(content().first { it.pkg == "p3" }.pinned)
        assertEquals(emptyList<String>(), prefs.pinnedApps)
    }

    @Test fun homeSourceHasAtMostSixPinnedFirstThenRecentlyLaunched() {
        source.list = apps(10); loaded()
        runBlocking { repo.setPinned("p9", true).join() }
        holder.open("p4")
        runBlocking { repo.markLaunched("p4").join() }
        val home = repo.apps.value
        assertEquals(6, home.size)
        assertEquals(listOf("p9", "p4"), home.take(2).map { it.id })
    }

    @Test fun openLaunchesAndRecordsTime() {
        loaded(); holder.open("p1")
        assertEquals(listOf("p1"), platform.launched)
        Thread.sleep(100)
        assertEquals(1_000L, prefs.lastUsed["p1"])
    }

    // A-10
    @Test fun aboutOpensSystemDetails() {
        loaded()
        runBlocking { holder.onMenuItem(MenuItem.About, "p2").join() }
        assertEquals(listOf("p2"), platform.details)
    }

    @Test fun moveCommitSavesOrderAndCancelDoesNot() {
        loaded()
        holder.startMove("p1"); holder.moveKey(MoveDir.Right)
        assertEquals("p1", holder.move.value?.pkg)
        holder.cancelMove()
        assertTrue(prefs.appOrder.isEmpty()); assertEquals(null, holder.move.value)
        holder.startMove("p1"); holder.moveKey(MoveDir.Right)
        runBlocking { holder.commitMove()!!.join() }
        assertEquals(listOf("p2", "p1", "p3"), prefs.appOrder)
        assertEquals(listOf("p2", "p1", "p3"), pkgs())
    }

    @Test fun uninstallCallsDaemonOnlyAfterConfirmation() {
        loaded()
        val job = holder.onMenuItem(MenuItem.Delete, "p2")
        assertNotEquals(null, gate.pending.value)
        assertFalse(daemon.calls.any { it.contains("uninstall") })
        gate.respond(true)
        runBlocking { job.join() }
        assertTrue(daemon.calls.contains("POST /api/apps/uninstall"))
    }

    @Test fun uninstallCancelledNeverCallsDaemon() {
        loaded()
        val job = holder.onMenuItem(MenuItem.Delete, "p2")
        gate.respond(false)
        runBlocking { job.join() }
        assertFalse(daemon.calls.any { it.contains("uninstall") })
        assertEquals(3, pkgs().size)
    }
}
