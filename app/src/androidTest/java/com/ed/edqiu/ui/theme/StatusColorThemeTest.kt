package com.ed.edqiu.ui.theme

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import com.ed.edqiu.data.model.LinkStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

@RunWith(AndroidJUnit4::class)
class StatusColorThemeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun statusColorUsesAppLightThemeInsteadOfSystemTheme() {
        val actual = mutableStateOf<Color?>(null)
        composeRule.setContent {
            EdqiuTheme(themeMode = ThemeMode.LIGHT) {
                val resolved = statusColor(LinkStatus.PENDING)
                SideEffect { actual.value = resolved }
            }
        }
        composeRule.runOnIdle {
            assertEquals(StatusPending, actual.value)
        }
    }

    @Test
    fun statusColorUsesAppDarkThemeInsteadOfSystemTheme() {
        val actual = mutableStateOf<Color?>(null)
        composeRule.setContent {
            EdqiuTheme(themeMode = ThemeMode.DARK) {
                val resolved = statusColor(LinkStatus.PENDING)
                SideEffect { actual.value = resolved }
            }
        }
        composeRule.runOnIdle {
            assertEquals(StatusPendingDark, actual.value)
        }
    }
}
