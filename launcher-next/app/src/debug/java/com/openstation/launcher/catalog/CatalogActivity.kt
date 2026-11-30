package com.openstation.launcher.catalog

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import com.openstation.launcher.app.settings.SettingsStore
import com.openstation.launcher.design.PaperSignalTheme

/** Отладочная Activity каталога (AC-106): `--es entry <id>` открывает одну запись. Не экспортируется, только debug. */
class CatalogActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val entry = CatalogEntries.find(intent.getStringExtra(EXTRA_ENTRY)) ?: CatalogEntries.all.first()
        setContent { PaperSignalTheme(SettingsStore.create(this).signalDigits) { CatalogHost(entry) } }
    }

    companion object {
        const val EXTRA_ENTRY = "entry"
    }
}

@Composable
private fun CatalogHost(entry: CatalogEntry) {
    // testTagsAsResourceId — чтобы `uiautomator dump` видел id записи.
    Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag(entry.id)) { entry.content() }
}
