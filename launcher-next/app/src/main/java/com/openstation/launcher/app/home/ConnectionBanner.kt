package com.openstation.launcher.app.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.openstation.launcher.R
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.fpx

/**
 * Баннер «Нет связи со станцией» (AC-110, H-04). Не фокусируется: появление не должно уводить фокус с текущего
 * элемента (H-11); повтор опроса — автоматический, раз в 5 с. Состояние передаётся значком, заголовком и подписью,
 * а не одним цветом (AC-113).
 */
@Composable
fun ConnectionBanner(modifier: Modifier = Modifier) {
    val t = PaperSignalTheme
    Row(
        modifier.testTag(BANNER_TAG).widthIn(max = 720.fpx).heightIn(min = 118.fpx).fillMaxWidth()
            .background(t.colors.card, t.shapes.card)
            .border(Tokens.OfflineBorder.fpx, t.colors.errorContainer, t.shapes.card)
            .padding(horizontal = Tokens.Gap24.fpx, vertical = Tokens.Gap16.fpx)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(Tokens.Gap16.fpx),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeIconView(HomeIcon.Alert, Tokens.IconSize.fpx, t.colors.error)
        Column {
            BasicText(stringResource(R.string.home_banner_offline_title), style = t.typography.bodyStrong.copy(color = t.colors.text))
            BasicText(
                stringResource(R.string.home_banner_offline_retry).uppercase(),
                style = t.typography.label.copy(color = t.colors.textSecondary),
            )
        }
    }
}

const val BANNER_TAG = "home.banner.offline"
