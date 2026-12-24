package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.ui.UpdateDialog
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class UpdateDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun aNewVersionCanBeDownloadedOrIgnored() {
        val pressed = mutableListOf<String>()
        compose.setContent { MyApplicationTheme { UpdateDialog("9.8.7", onDownload = { pressed += "download" }, onIgnore = { pressed += "ignore" }) } }
        compose.onNodeWithText("LiveSub 9.8.7 is out. You have ${BuildConfig.VERSION_NAME}.").assertIsDisplayed()
        compose.onNodeWithTag("update_download").performClick()
        compose.onNodeWithTag("update_ignore").performClick()
        assertEquals(listOf("download", "ignore"), pressed)
    }
}
