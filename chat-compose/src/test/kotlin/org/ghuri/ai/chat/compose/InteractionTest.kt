// What a tap does: send, the starters, confirm and cancel (one change, many, allow for this conversation), stop,
// try again, the problems' buttons, the conversation list, and what survives a rotation.
package org.ghuri.ai.chat.compose

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import org.ghuri.ai.chat.Decision
import org.ghuri.ai.chat.GhuriChat
import org.ghuri.ai.chat.GhuriChatConfig
import org.ghuri.ai.chat.ProblemCode
import org.ghuri.ai.chat.SessionInfo
import org.ghuri.ai.chat.SessionProvider
import org.ghuri.ai.chat.SignedOutException
import org.ghuri.ai.chat.labelsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.TimeZone

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class InteractionTest {
    @get:Rule val rule = createComposeRule()
    private val en = labelsFor("en", GarageWords)
    private val bn = labelsFor("bn", GarageWords)

    @Before
    fun dhaka() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Dhaka"))
    }

    private fun show(frame: Frame, bangla: Boolean = false): FakeActions {
        val actions = FakeActions()
        rule.setContent { FrameScreen(frame, Variant(dark = false, bn = bangla), actions) }
        return actions
    }

    @Test
    fun sendsWhatWasWrittenAndClearsTheDraft() {
        val actions = show(Fixtures.empty)
        rule.onNodeWithTag(GhuriChatTags.SEND).assertIsNotEnabled()
        rule.onNodeWithTag(GhuriChatTags.COMPOSER).performTextInput("Katan er stock 20 kore dao")
        rule.onNodeWithTag(GhuriChatTags.SEND).assertIsEnabled().performClick()
        assertEquals(listOf("send:Katan er stock 20 kore dao"), actions.calls)
        rule.onNodeWithText("Katan er stock 20 kore dao").assertDoesNotExist()
    }

    @Test
    fun aStarterSendsItsText() {
        val actions = show(Fixtures.empty)
        rule.onNodeWithText("Which parts are running low?").performClick()
        assertEquals(listOf("send:Which parts are running low?"), actions.calls)
    }

    @Test
    fun confirmsOneChange() {
        val actions = show(Fixtures.confirmOne)
        rule.onNodeWithText(en.confirm).performScrollTo().performClick()
        assertEquals(listOf(listOf(Decision("ap1", approved = true))), actions.decisions)
    }

    @Test
    fun cancelsOneChange() {
        val actions = show(Fixtures.confirmOne)
        rule.onNodeWithText(en.cancel).performScrollTo().performClick()
        assertEquals(listOf(listOf(Decision("ap1", approved = false))), actions.decisions)
    }

    @Test
    fun allowsForThisConversation() {
        val actions = show(Fixtures.confirmOne)
        rule.onNodeWithText(en.allowChoice).performScrollTo().performClick()
        assertEquals(listOf(listOf(Decision("ap1", approved = true, allowForConversation = true))), actions.decisions)
    }

    @Test
    fun showsTheExactValues() {
        show(Fixtures.confirmOne)
        rule.onNodeWithText(en.exactValues).performScrollTo().performClick()
        rule.onNodeWithText("\"part\": \"BP-220\"", substring = true).assertExists()
    }

    @Test
    fun confirmsAllWhenAllAreTicked() {
        val actions = show(Fixtures.confirmMany)
        rule.onNodeWithText(en.confirmN(23)).performScrollTo().performClick()
        assertEquals(listOf("approveAll:false"), actions.calls)
    }

    @Test
    fun anUntickedChangeIsCancelled() {
        val actions = show(Fixtures.confirmMany)
        rule.onNodeWithText("Oil filter · shelf B2").performScrollTo().performClick()
        rule.onNodeWithText(en.many.ticked(4, 5)).assertExists()
        rule.onNodeWithText(en.confirmN(22)).performScrollTo().performClick()
        val sent = actions.decisions.single()
        assertEquals(23, sent.size)
        assertEquals(listOf("stock-0"), sent.filter { !it.approved }.map { it.approvalId })
    }

    @Test
    fun cancelsAll() {
        val actions = show(Fixtures.confirmMany)
        rule.onNodeWithText(en.cancelAll).performScrollTo().performClick()
        assertEquals(listOf("rejectAll"), actions.calls)
    }

    @Test
    fun stopsAReplyBeingWritten() {
        val actions = show(Fixtures.streaming)
        rule.onNodeWithTag(GhuriChatTags.SEND).assertDoesNotExist()
        rule.onNodeWithContentDescription(en.stop).performClick()
        assertEquals(listOf("stop"), actions.calls)
    }

    @Test
    fun triesAgainWhenBusy() {
        val actions = show(Fixtures.busy)
        rule.onNodeWithText(en.tryAgain).performScrollTo().performClick()
        rule.onNodeWithText(en.dismiss).performScrollTo().performClick()
        assertEquals(listOf("retry", "dismiss"), actions.calls)
    }

    @Test
    fun refusedOffersOnlyANewConversation() {
        val actions = show(Fixtures.refused)
        rule.onNodeWithText(en.tryAgain).assertDoesNotExist()
        rule.onNodeWithText(en.newConversation).performScrollTo().performClick()
        assertEquals(listOf("new"), actions.calls)
    }

    @Test
    fun aFullConversationContinuesInANewOne() {
        val actions = show(Fixtures.full)
        rule.onNodeWithTag(GhuriChatTags.SEND).assertIsNotEnabled()
        rule.onNodeWithText(en.full.`continue`).performScrollTo().performClick()
        rule.onNodeWithText(en.full.startEmpty).performScrollTo().performClick()
        assertEquals(listOf("continue", "new"), actions.calls)
    }

    @Test
    fun pausedCannotSendAndTriesAgain() {
        val actions = show(Fixtures.paused)
        rule.onNodeWithText(en.pausedPlaceholder).assertExists()
        rule.onNodeWithText(en.tryAgain).performScrollTo().performClick()
        assertEquals(listOf("resume"), actions.calls)
    }

    @Test
    fun offlineTriesAgain() {
        val actions = show(Fixtures.offline)
        rule.onNodeWithText(en.problem(ProblemCode.Unavailable).title).assertExists()
        rule.onNodeWithText(en.tryAgain).performScrollTo().performClick()
        assertEquals(listOf("retry"), actions.calls)
    }

    @Test
    fun anAllowanceIsTakenBack() {
        val actions = show(Fixtures.allowed)
        rule.onNodeWithText(en.footerAllowed).assertExists()
        rule.onNodeWithText(en.askEveryTime).performClick()
        assertEquals(listOf("revoke:add_part_to_job"), actions.calls)
    }

    @Test
    fun aFailedPhotoIsUploadedAgainOrRemoved() {
        val actions = show(Fixtures.photos)
        // A photo that failed to upload holds the message back until it is retried or removed.
        rule.onNodeWithTag(GhuriChatTags.COMPOSER).performTextInput("x")
        rule.onNodeWithTag(GhuriChatTags.SEND).assertIsNotEnabled()
        rule.onNodeWithContentDescription(en.photoProblem.upload).performClick()
        assertTrue("retryUpload:up3" in actions.calls)
    }

    @Test
    fun opensAConversationFromTheList() {
        val actions = show(Fixtures.streaming)
        rule.onNodeWithContentDescription(en.history).performClick()
        rule.onNodeWithTag(GhuriChatTags.CONVERSATIONS).assertIsDisplayed()
        rule.onNodeWithText("New oil filter price").performClick()
        assertEquals(listOf("list:0", "open:c-oil"), actions.calls)
        rule.onNodeWithTag(GhuriChatTags.CONVERSATIONS).assertDoesNotExist()
    }

    @Test
    fun startsANewConversationFromTheList() {
        val actions = show(Fixtures.streaming)
        rule.onNodeWithContentDescription(en.history).performClick()
        rule.onNodeWithText(en.newConversation, useUnmergedTree = true).performClick()
        assertEquals(listOf("list:0", "new"), actions.calls)
    }

    @Test
    fun speaksBangla() {
        val actions = show(Fixtures.confirmOne, bangla = true)
        rule.onNodeWithText(bn.needsOk).assertExists()
        rule.onNodeWithContentDescription(bn.send).assertExists()
        rule.onNodeWithText(bn.confirm).performScrollTo().performClick()
        assertEquals(1, actions.decisions.size)
    }

    @Test
    fun buttonsAreAtLeast48dp() {
        show(Fixtures.empty)
        for (d in listOf(en.send, en.history, en.newChat, en.attachPhoto)) {
            // Material's icon buttons draw 40dp and take touches over 48dp.
            rule.onNodeWithContentDescription(d).assertTouchHeightIsEqualTo(48.dp).assertTouchWidthIsEqualTo(48.dp)
        }
    }

    @Test
    fun theDraftSurvivesRotation() {
        val tester = StateRestorationTester(rule)
        tester.setContent { FrameScreen(Fixtures.empty, Variants.first()) }
        rule.onNodeWithTag(GhuriChatTags.COMPOSER).performTextInput("half a message")
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("half a message").assertExists()
    }

    @Test
    fun theScreenAsksForCapabilitiesWhenShown() {
        // A real chat whose app says nobody is signed in: the session is never started, so no request is ever sent.
        // (The core keeps a failed capabilities request quiet: "signed out" shows on the first send, not here.)
        val asked = CompletableDeferred<Unit>()
        val chat = GhuriChat(
            GhuriChatConfig(apiUrl = "https://ai.example.com", words = GarageWords),
            object : SessionProvider {
                override suspend fun start(): SessionInfo {
                    asked.complete(Unit)
                    throw SignedOutException()
                }
                override suspend fun refreshUserToken(sessionId: String) {}
            },
        )
        rule.setContent { MaterialTheme(LightScheme) { GhuriChatScreen(chat) } }
        rule.waitUntil(5_000) { asked.isCompleted }
        rule.onNodeWithText(en.emptyTitle).assertExists()
        chat.close()
    }
}
