// Every mockup frame (and the problems the mockups do not draw) rendered from a fixed ChatState on a Pixel 7-sized
// screen, light and dark, English and Bangla. The images go to src/test/screenshots/.
package org.ghuri.ai.chat.compose

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.ghuri.ai.chat.labelsFor
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.TimeZone

/** One way of drawing a frame. */
data class Variant(val dark: Boolean, val bn: Boolean) {
    val suffix: String get() = (if (dark) "dark" else "light") + "_" + (if (bn) "bn" else "en")
}

val Variants = listOf(Variant(dark = false, bn = false), Variant(dark = true, bn = false), Variant(dark = false, bn = true))

@Composable
fun FrameScreen(frame: Frame, variant: Variant, actions: GhuriChatActions = FakeActions()) {
    MaterialTheme(colorScheme = if (variant.dark) DarkScheme else LightScheme) {
        CompositionLocalProvider(LocalNow provides { Fixtures.NOW }) {
            GhuriChatContent(
                state = frame.state,
                labels = labelsFor(if (variant.bn) "bn" else "en", GarageWords),
                actions = actions,
                words = words(variant.bn),
                conversationTitle = frame.title,
                onBack = {},
            )
        }
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val rule = createComposeRule()

    @Before
    fun dhaka() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Dhaka"))
    }

    /** Draws [frame] in every variant; [before] does what the mockup shows the user doing (ticks, a draft). */
    private fun capture(frame: Frame, name: String = frame.name, before: (Variant) -> Unit = {}) {
        var variant by mutableStateOf(Variants.first())
        rule.setContent { key(variant) { FrameScreen(frame, variant) } }
        for (v in Variants) {
            variant = v
            rule.waitForIdle()
            before(v)
            rule.waitForIdle()
            rule.onRoot().captureRoboImage("src/test/screenshots/${name}_${v.suffix}.png")
        }
    }

    @Test fun a1Empty() = capture(Fixtures.empty)

    @Test fun a2Streaming() = capture(Fixtures.streaming)

    @Test fun a3ConfirmOne() = capture(Fixtures.confirmOne)

    // The mockup shows one stock change unticked.
    @Test fun a4ConfirmMany() = capture(Fixtures.confirmMany) { rule.onNodeWithText("Oil filter · shelf B2").performClick() }

    // A line of the compact list opened to every change and exactly what will be sent.
    @Test fun a4LineOpened() = capture(Fixtures.confirmMany, "A4_confirm_many_line_opened") { v ->
        rule.onAllNodesWithContentDescription(labelsFor(if (v.bn) "bn" else "en").many.details)[0].performScrollTo().performClick()
    }

    // The mockup shows a draft being written next to the photos.
    @Test fun a5Photos() = capture(Fixtures.photos) { rule.onNodeWithTag(GhuriChatTags.COMPOSER).performTextInput("পেছনের দরজার ছবিও দিলাম") }

    @Test fun a6Busy() = capture(Fixtures.busy)

    @Test fun a6Refused() = capture(Fixtures.refused)

    @Test fun a7Full() = capture(Fixtures.full)

    @Test fun a8Conversations() = capture(Fixtures.streaming, "A8_conversations") { v ->
        rule.onNodeWithContentDescription(labelsFor(if (v.bn) "bn" else "en").history).performClick()
    }

    @Test fun m1Switched() = capture(Fixtures.switched)

    @Test fun m2JustSwitched() = capture(Fixtures.justSwitched)

    @Test fun m3Limit() = capture(Fixtures.limit)

    @Test fun signedOut() = capture(Fixtures.signedOut)

    @Test fun paused() = capture(Fixtures.paused)

    @Test fun offline() = capture(Fixtures.offline)

    @Test fun throttled() = capture(Fixtures.throttled)

    @Test fun allowed() = capture(Fixtures.allowed)

    @Test fun continued() = capture(Fixtures.continued)

    // The draft says what to change, so the note under the chips is the limit.
    @Test fun a9Selections() = capture(Fixtures.selections) { v ->
        rule.onNodeWithTag(GhuriChatTags.COMPOSER).performTextInput(if (v.bn) "এই দুটো একটু বড় করো" else "Make these two bigger")
    }

    @Test fun selectionsBlocked() = capture(Fixtures.selectionsBlocked)

    // A page body (HTML) reads as words, under its label; the tags are only in the exact values.
    @Test fun confirmPage() = capture(Fixtures.confirmPage)

    @Test fun selectionsRefused() = capture(Fixtures.selectionsRefused)
}
