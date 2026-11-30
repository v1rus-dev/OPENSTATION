package com.openstation.launcher

import android.content.ComponentName
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** IntentRouter → экран (AC-143): имя компонента-алиаса выбирает экран, extras не читаются. */
@RunWith(RobolectricTestRunner::class)
class MainActivityTest {
    @get:Rule val rule = createEmptyComposeRule()

    private fun intentTo(className: String?) = Intent(Intent.ACTION_MAIN).apply {
        if (className != null) component = ComponentName("com.openstation.launcher", "com.openstation.launcher.$className")
    }

    @Test fun launchWithoutComponentShowsHome() {
        Robolectric.buildActivity(MainActivity::class.java, intentTo(null)).setup()
        rule.onNodeWithTag("launcher-root-home").assertIsDisplayed()
    }

    @Test fun aliasNameSelectsScreen() {
        Robolectric.buildActivity(MainActivity::class.java, intentTo("YandexMusicActivity")).setup()
        rule.onNodeWithTag("launcher-root-yandex_music").assertIsDisplayed()
    }

    @Test fun newIntentWithOtherAliasSwitchesScreen() {
        val controller = Robolectric.buildActivity(MainActivity::class.java, intentTo(null)).setup()
        controller.newIntent(intentTo("RemoteSetupActivity"))
        rule.onNodeWithTag("launcher-root-remote_setup").assertIsDisplayed()
    }

    @Test fun extrasDoNotAffectRouting() {
        val intent = intentTo(null).putExtra("go_home", false).putExtra("destination", "YANDEX_MUSIC")
        Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        rule.onNodeWithTag("launcher-root-home").assertIsDisplayed()
    }
}
