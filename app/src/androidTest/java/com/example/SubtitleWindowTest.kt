package com.example

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.dp
import com.example.overlay.OverlaySettings
import com.example.overlay.OverlaySubtitle
import com.example.i18n.uiText
import com.example.overlay.OverlayTheme
import com.example.overlay.SubtitleStyle
import com.example.ui.components.SubtitleOverlay
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The floating subtitle window, without the service around it. */
class SubtitleWindowTest {
    @get:Rule val compose = createComposeRule()

    private val subtitles = MutableSharedFlow<OverlaySubtitle>(extraBufferCapacity = 16)
    private var settings by mutableStateOf(OverlaySettings(lingerTimeSeconds = 1f))
    private var isListening by mutableStateOf(true)
    private var closes = 0
    private var backdrop = Color.Transparent

    private fun show(widthDp: Int = 340) = compose.setContent {
        MyApplicationTheme {
            Box(Modifier.width(widthDp.dp).background(backdrop)) {
                SubtitleOverlay(
                    subtitles = subtitles, partialText = "", isListening = isListening, settings = settings,
                    onSettingsChanged = { settings = it }, onClose = { closes++ }, onMove = { _, _ -> }, onMoveEnd = {},
                    onResizeWidth = {}, onResizeEnd = {}, onControlsVisibilityChanged = { _, _ -> }
                )
            }
        }
    }

    private fun say(id: Long, original: String, translation: String, isFinal: Boolean = true) {
        compose.waitForIdle()
        assertTrue(subtitles.tryEmit(OverlaySubtitle(original, translation, isFinal, id)))
        // Roll-up lets the words in one by one
        compose.waitUntil(timeoutMillis = 3_000) { compose.onAllNodesWithText(translation, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Where the text begins and how high the window is, every 50 ms while a long sentence comes in. */
    private fun watchALongSentence(): List<Pair<Int, Int>> {
        settings = settings.copy(lingerTimeSeconds = 0f, showOriginal = false, maxSubtitleLines = 2)
        show()
        say(1, "x", "Good morning my friend.")
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { assertTrue(subtitles.tryEmit(OverlaySubtitle("y", "I missed my sister and her friend, but along the way there were two people in wheelchairs, as well as people who pushed them", true, 2))) }
        return List(120) {
            compose.mainClock.advanceTimeBy(50)
            val text = compose.onNodeWithText("Good morning my friend", substring = true).fetchSemanticsNode().positionInRoot.y.toInt()
            text to compose.onNodeWithTag("floating_subtitle_window").fetchSemanticsNode().size.height
        }
    }

    @Test
    fun theWindowGrowsAndTheLinesBeingReadStayWhereTheyAre() {
        val steps = watchALongSentence()
        val first = steps.first().first
        assertTrue("the text moved: ${steps.map { it.first }.distinct()}", steps.all { it.first == first })
        assertTrue("it got longer: ${steps.map { it.second }.distinct()}", steps.last().second > steps.first().second)
        assertTrue("and never shorter meanwhile", steps.zipWithNext().all { (a, b) -> b.second >= a.second })
    }

    @Test
    fun theTopLineNeverBlinksWhileTheWindowGrows() {
        settings = settings.copy(lingerTimeSeconds = 0f, showOriginal = false, maxSubtitleLines = 2)
        show()
        say(1, "x", "Good morning my friend, it is so good to see you here again.")
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { assertTrue(subtitles.tryEmit(OverlaySubtitle("y", "I missed my sister and her friend along the way", true, 2))) }
        val inkPerFrame = List(150) {
            compose.mainClock.advanceTimeByFrame()
            val image = compose.onNodeWithTag("floating_translated_subtitle_text").captureToImage()
            val pixels = image.toPixelMap(height = 40)
            (0 until pixels.height).sumOf { y -> (0 until pixels.width).count { x -> pixels[x, y].luminance() > 0.4f } }
        }
        assertTrue("a frame without the top line: ${inkPerFrame.distinct()}", inkPerFrame.min() > inkPerFrame.max() / 2)
    }

    @Test
    fun anEmptyWindowIsFilledBeforeItGrows() {
        settings = settings.copy(lingerTimeSeconds = 0f, showOriginal = false, maxSubtitleLines = 4)
        show()
        compose.waitForIdle()
        val empty = compose.onNodeWithTag("floating_subtitle_window").fetchSemanticsNode().size.height
        say(1, "x", "I missed my sister and her friend, but along the way there were two people")
        compose.waitForIdle()
        assertEquals(empty, compose.onNodeWithTag("floating_subtitle_window").fetchSemanticsNode().size.height)
    }

    @Test
    fun withoutGrowingTheWindowKeepsItsSize() {
        settings = settings.copy(growsWithText = false)
        val steps = watchALongSentence()
        assertEquals(1, steps.map { it.second }.distinct().size)
        assertTrue("the lines roll up instead", steps.last().first < steps.first().first)
    }

    @Test
    fun anArabicLineThatBeginsWithAnEnglishWordStartsOnTheRight() {
        settings = settings.copy(lingerTimeSeconds = 0f, showOriginal = true)
        show()
        say(1, "The iPhone is expensive", "iPhone الجديد أغلى من القديم")
        fun directionOf(text: String): ResolvedTextDirection {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(text, substring = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            return layouts.single().getParagraphDirection(0)
        }
        compose.waitForIdle()
        assertEquals(ResolvedTextDirection.Rtl, directionOf("القديم"))
        assertEquals("the speech keeps its own direction", ResolvedTextDirection.Ltr, directionOf("The iPhone"))
    }

    @Test
    fun captionsInTheSpokenLanguageDontRepeatTheSpeech() {
        show()
        settings = settings.copy(lingerTimeSeconds = 0f, showOriginal = true)
        say(1, "Good morning my friend how are you", "Good morning my", isFinal = false)
        compose.onNodeWithText("my friend how", substring = true).assertDoesNotExist()
        say(2, "Guten Morgen", "Good day")
        compose.onNodeWithText("Guten Morgen").assertIsDisplayed()
    }

    @Test
    fun wordsComeInOneAfterAnother() {
        show()
        settings = settings.copy(lingerTimeSeconds = 0f, showOriginal = false)
        say(1, "x", "Good morning.")
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { assertTrue(subtitles.tryEmit(OverlaySubtitle("y", "How are you today my friend", true, 2))) }
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText("Good morning. How").assertExists()
        compose.onNodeWithText("friend", substring = true).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithText("Good morning. How are you today my friend").assertExists()
    }

    @Test
    fun subtitlesKeepComingWhenTheyArriveDuringAFade() {
        var partial by mutableStateOf("")
        settings = settings.copy(style = SubtitleStyle.MOVIE)
        compose.setContent {
            MyApplicationTheme {
                SubtitleOverlay(
                    subtitles = subtitles, partialText = partial, isListening = true, settings = settings,
                    onSettingsChanged = { settings = it }, onClose = {}, onMove = { _, _ -> }, onMoveEnd = {},
                    onResizeWidth = {}, onResizeEnd = {}, onControlsVisibilityChanged = { _, _ -> }
                )
            }
        }
        say(1, "eins", "one")
        compose.mainClock.autoAdvance = false
        // Into the fade that starts after the linger time
        compose.mainClock.advanceTimeBy(1_150)
        compose.runOnUiThread {
            assertTrue(subtitles.tryEmit(OverlaySubtitle("zwei", "two", true, 2)))
            partial = "drei"
        }
        compose.mainClock.advanceTimeBy(100)
        compose.mainClock.autoAdvance = true
        settings = settings.copy(style = SubtitleStyle.LIVE)
        say(3, "drei", "three")
        compose.onNodeWithText("three", substring = true).assertExists()
    }

    @Test
    fun everyStyleShowsTheTranslationAndWhatWasSaid() {
        show()
        for ((index, style) in SubtitleStyle.entries.withIndex()) {
            settings = settings.copy(style = style, lingerTimeSeconds = 0f)
            say(index + 1L, "bonjour $style", "hello $style")
            compose.onNodeWithText("hello $style", substring = true).assertIsDisplayed()
            compose.onNodeWithText("bonjour $style").assertIsDisplayed()
        }
        settings = settings.copy(showOriginal = false)
        compose.onNodeWithText("bonjour LIVE").assertDoesNotExist()
    }

    @Test
    fun aWiderWindowFillsItsLinesWithShortSentences() {
        show(widthDp = 380)
        settings = settings.copy(lingerTimeSeconds = 0f, showOriginal = false)
        val said = listOf("Yes.", "I know.", "Come here.", "Look at that!")
        said.forEachIndexed { index, text -> say(index + 1L, "x$index", text) }
        compose.onNodeWithText(said.joinToString(" ")).assertIsDisplayed()
    }

    @Test
    fun captionsInTheSpokenLanguageAreShownOnce() {
        show()
        settings = settings.copy(lingerTimeSeconds = 0f)
        say(1, "good morning", "good morning")
        compose.onAllNodesWithText("good morning").assertCountEquals(1)
        say(2, "bonjour", "hello")
        compose.onNodeWithText("bonjour").assertIsDisplayed()
    }

    @Test
    fun theStateStaysReadableWhileNothingIsSaid() {
        show()
        settings = settings.copy(opacity = 1f)
        Thread.sleep(2_000) // longer than the linger time
        assertIsVisible("Listening…")
        isListening = false
        Thread.sleep(2_000)
        assertIsVisible("Press Start in LiveSub")
        settings = settings.copy(isPaused = true)
        Thread.sleep(2_000)
        assertIsVisible("Paused")
    }

    @Test
    fun withoutABackgroundOnlyTheLettersShow() {
        backdrop = Color.Green
        show()
        settings = settings.copy(opacity = 0f, lingerTimeSeconds = 0f)
        say(1, "bonjour", "hello")
        compose.onNodeWithTag("floating_subtitle_window").performTouchInput { doubleClick(center) } // controls away
        Thread.sleep(4_000) // so is the double-tap hint
        val image = compose.onNodeWithTag("floating_subtitle_window").captureToImage().toPixelMap()
        val pixels = (0 until image.width).flatMap { x -> (0 until image.height).map { y -> image[x, y] } }
        val green = pixels.count { it == Color.Green }
        assertTrue("Only $green of ${pixels.size} pixels show the video", green > pixels.size * 0.7f)
        assertTrue("The letters are gone", pixels.any { it.luminance() > 0.9f })
        assertTrue("The outline is gone", pixels.any { it.luminance() < 0.05f })
    }

    /** Looks at the pixels: a faded-out text still counts as displayed for the test library. */
    private fun assertIsVisible(text: String) {
        val image = compose.onNodeWithText(text).captureToImage().toPixelMap()
        val brightest = (0 until image.width step 2).maxOf { x -> (0 until image.height step 2).maxOf { y -> image[x, y].luminance() } }
        assertTrue("\"$text\" has faded away ($brightest)", brightest > 0.4f)
    }

    @Test
    fun aDoubleTapHidesTheControlsAndBringsThemBack() {
        show()
        say(1, "bonjour", "hello")
        compose.onNodeWithTag("close_subtitle_button").assertIsDisplayed()
        compose.onNodeWithTag("floating_subtitle_window").performTouchInput { doubleClick(center) }
        compose.waitForIdle()
        compose.onNodeWithTag("close_subtitle_button").assertDoesNotExist()
        compose.onNodeWithTag("floating_subtitle_window").performTouchInput { doubleClick(center) }
        compose.waitForIdle()
        compose.onNodeWithTag("close_subtitle_button").performClick()
        assertEquals(1, closes)
    }

    @Test
    fun everySettingWorksInTheNarrowestWindow() {
        show(widthDp = 224)
        for (button in listOf("Lock position", "Pause", "Subtitle settings", "Stop and close")) {
            compose.onNodeWithContentDescription(button).assertIsDisplayed()
        }
        compose.onNodeWithTag("adjust_subtitle_style_button").performClick()
        compose.waitForIdle()

        val size = settings.fontSizeSp
        compose.onNodeWithContentDescription("Larger text").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(size + 1, settings.fontSizeSp)
        compose.onNodeWithContentDescription("More: Lines").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(3, settings.maxSubtitleLines)
        for (style in listOf(SubtitleStyle.MOVIE, SubtitleStyle.LIVE, SubtitleStyle.ROLL_UP)) {
            compose.onNodeWithTag("style_${style.name.lowercase()}_button").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithTag("style_${style.name.lowercase()}_button").assertIsSelected()
            assertEquals(style, settings.style)
        }
        for (theme in listOf(OverlayTheme.OLED_BLACK, OverlayTheme.FROST_CLEAN, OverlayTheme.NEON_CYBER, OverlayTheme.CINEMA_DARK)) {
            compose.onNodeWithContentDescription(uiText(theme.titleRes)).performScrollTo().assertIsDisplayed().performClick()
            assertEquals(theme, settings.theme)
        }
    }
}
