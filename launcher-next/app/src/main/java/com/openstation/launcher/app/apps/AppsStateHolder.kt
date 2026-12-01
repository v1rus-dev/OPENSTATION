package com.openstation.launcher.app.apps

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Stable
import com.openstation.launcher.app.confirm.ConfirmDialogPolicy
import com.openstation.launcher.app.confirm.ConfirmGate
import com.openstation.launcher.app.confirm.ConfirmResult
import com.openstation.launcher.daemon.DaemonResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Действия платформы: запуск приложения и системный экран сведений («О приложении»). */
interface AppsPlatform {
    fun launch(pkg: String): Boolean
    fun showDetails(pkg: String): Boolean
}

class AndroidAppsPlatform(private val context: Context) : AppsPlatform {
    override fun launch(pkg: String): Boolean {
        val pm = context.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return false
        return start(intent)
    }

    override fun showDetails(pkg: String): Boolean =
        start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)))

    private fun start(intent: Intent): Boolean = runCatching {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrDefault(false)
}

/**
 * Логика экрана «Приложения» (AC-111): меню плитки, режим перемещения, закрепление, скрытие, удаление через
 * [ConfirmGate] (демон — только после [ConfirmResult.Confirmed], AC-145), «О приложении». Список и настройки — в
 * [AppsRepository]; [uninstall] — вызов `apps/uninstall` демона. [io] — диспетчер для загрузки значков.
 */
@Stable
class AppsStateHolder(
    private val scope: CoroutineScope,
    val repo: AppsRepository,
    private val gate: ConfirmGate,
    private val uninstall: suspend (String) -> DaemonResult<*>,
    private val platform: AppsPlatform,
    private val io: CoroutineDispatcher,
) {
    val state: StateFlow<AppsState> get() = repo.state

    private val _menuPkg = MutableStateFlow<String?>(null)
    /** Приложение, для которого открыто меню. */
    val menuPkg: StateFlow<String?> = _menuPkg.asStateFlow()

    private val _move = MutableStateFlow<MoveMode?>(null)
    val move: StateFlow<MoveMode?> = _move.asStateFlow()

    fun start(): Job = repo.refresh()
    fun retry(): Job = repo.refresh(showLoading = true)

    fun open(pkg: String) {
        if (platform.launch(pkg)) repo.markLaunched(pkg)
    }

    fun openMenu(pkg: String) { _menuPkg.value = pkg }
    fun closeMenu() { _menuPkg.value = null }

    private fun entry(pkg: String): AppEntry? = (state.value as? AppsState.Content)?.apps?.firstOrNull { it.pkg == pkg }

    /** Действие пункта меню; вызывающий закрывает слой меню. */
    fun onMenuItem(item: MenuItem, pkg: String): Job = scope.launch {
        when (item) {
            MenuItem.Open -> open(pkg)
            MenuItem.Pin -> repo.setPinned(pkg, entry(pkg)?.pinned != true).join()
            MenuItem.Move -> startMove(pkg)
            MenuItem.Hide -> repo.hide(pkg).join()
            MenuItem.About -> platform.showDetails(pkg)
            MenuItem.Delete -> uninstallWithConfirm(pkg)
        }
    }

    private suspend fun uninstallWithConfirm(pkg: String) {
        val name = entry(pkg)?.label ?: pkg
        closeMenu()
        val r = gate.confirm(ConfirmDialogPolicy.spec(ConfirmDialogPolicy.ROUTE_APPS_UNINSTALL, mapOf("name" to name)))
        if (r is ConfirmResult.Confirmed) {
            uninstall(pkg)
            repo.refresh(showLoading = false).join()
        }
    }

    // --- режим перемещения ---

    fun startMove(pkg: String) {
        val order = (state.value as? AppsState.Content)?.apps?.map { it.pkg } ?: return
        if (pkg in order) _move.value = MoveMode(pkg, order, order)
    }

    fun moveKey(dir: MoveDir) { _move.value = _move.value?.move(dir) }

    /** OK: порядок сохраняется. */
    fun commitMove(): Job? {
        val m = _move.value ?: return null
        _move.value = null
        return repo.saveOrder(m.commit())
    }

    /** Back: прежний порядок. */
    fun cancelMove() { _move.value = null }

    // --- значки ---

    fun peekIcon(pkg: String) = repo.icons?.peek(pkg)
    suspend fun icon(pkg: String) = repo.icons?.let { c -> withContext(io) { c.get(pkg) } }
}
