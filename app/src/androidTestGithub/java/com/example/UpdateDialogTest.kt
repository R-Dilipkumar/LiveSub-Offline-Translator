package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.ui.theme.MyApplicationTheme
import com.example.update.ReleaseFile
import com.example.update.UpdateDialog
import com.example.update.UpdateProblem
import com.example.update.UpdateState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class UpdateDialogTest {
    @get:Rule val compose = createComposeRule()

    private val pressed = mutableListOf<String>()
    private var state by mutableStateOf<UpdateState>(UpdateState.Offer("9.8.7", patch = null, fullSize = null))

    private fun show(first: UpdateState) {
        state = first
        compose.setContent {
            MyApplicationTheme { UpdateDialog(state, onUpdate = { pressed += "update" }, onBrowser = { pressed += "browser $it" }, onIgnore = { pressed += "ignore" }) }
        }
    }

    @Test
    fun aNewVersionCanBeDownloadedOrIgnored() {
        show(UpdateState.Offer("9.8.7", patch = null, fullSize = 71_000_000))
        compose.onNodeWithText("LiveSub 9.8.7 is out. You have ${BuildConfig.VERSION_NAME}.").assertIsDisplayed()
        compose.onNodeWithText("71 MB", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("update_download").performClick()
        compose.onNodeWithTag("update_ignore").performClick()
        assertEquals(listOf("browser 9.8.7", "ignore"), pressed)
    }

    @Test
    fun aSmallUpdateShowsItsRealSizeAndFallsBackToTheFullApp() {
        val offer = UpdateState.Offer("9.8.7", ReleaseFile("a.patch", 2_700_000, "x"), fullSize = 71_000_000)
        show(offer)
        compose.onNodeWithText("2.7 MB", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("update_download").performClick()
        state = offer.copy(problem = UpdateProblem.SUBTITLES_RUNNING)
        compose.onNodeWithTag("update_problem").assertIsDisplayed()
        compose.onNodeWithTag("update_download").performClick()
        state = offer.copy(problem = UpdateProblem.FAILED)
        compose.onNodeWithText("71 MB", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("update_download").performClick()
        assertEquals(listOf("update", "update", "browser 9.8.7"), pressed)
    }

    @Test
    fun aRunningUpdateShowsHowFarItIsAndCanBeStopped() {
        show(UpdateState.Downloading(40))
        compose.onNodeWithText("40%", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("update_download").assertDoesNotExist()
        state = UpdateState.Preparing
        compose.onNodeWithTag("update_ignore").performClick()
        assertEquals(listOf("ignore"), pressed)
    }
}
