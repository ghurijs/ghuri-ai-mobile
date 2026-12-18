// Fixed states for every mockup frame (design/mobile-chat-android-1.png and -2.png in ghuri-ai), plus the problems the
// mockups do not draw. GoGarageBD's content, as in the mockups.
package org.ghuri.ai.chat.compose

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.ghuri.ai.chat.Allowance
import org.ghuri.ai.chat.Attachment
import org.ghuri.ai.chat.AttachmentDefaults
import org.ghuri.ai.chat.AttachmentLimits
import org.ghuri.ai.chat.AttachmentsPart
import org.ghuri.ai.chat.ChangePreview
import org.ghuri.ai.chat.ChatMessage
import org.ghuri.ai.chat.ChatNotice
import org.ghuri.ai.chat.ChatNoticeKind
import org.ghuri.ai.chat.ChatState
import org.ghuri.ai.chat.ChatStatus
import org.ghuri.ai.chat.ComposerSelection
import org.ghuri.ai.chat.ContinuedFrom
import org.ghuri.ai.chat.ConversationList
import org.ghuri.ai.chat.ConversationSummary
import org.ghuri.ai.chat.Decision
import org.ghuri.ai.chat.LocalWord
import org.ghuri.ai.chat.PageSelection
import org.ghuri.ai.chat.PendingApproval
import org.ghuri.ai.chat.PhotoSource
import org.ghuri.ai.chat.PlaceWords
import org.ghuri.ai.chat.Problem
import org.ghuri.ai.chat.ProblemCode
import org.ghuri.ai.chat.Role
import org.ghuri.ai.chat.SelectionsPart
import org.ghuri.ai.chat.SourcePlace
import org.ghuri.ai.chat.TextPart
import org.ghuri.ai.chat.ToolPart
import org.ghuri.ai.chat.ToolState
import org.ghuri.ai.chat.Upload
import org.ghuri.ai.chat.UploadError
import org.ghuri.ai.chat.UploadStatus

val GarageWords = PlaceWords(place = LocalWord("garage", "গ্যারেজ"), screen = LocalWord("app", "অ্যাপ"))

val LightScheme = lightColorScheme(
    primary = Color(0xFF9B1B30),
    onPrimary = Color.White,
    surface = Color.White,
    background = Color.White,
    surfaceContainerHigh = Color(0xFFF1F1F3),
    surfaceContainer = Color(0xFFF6F6F7),
)
val DarkScheme = darkColorScheme(
    primary = Color(0xFFD23B53),
    onPrimary = Color.White,
    surface = Color(0xFF161618),
    background = Color(0xFF161618),
    surfaceContainerHigh = Color(0xFF2A2A2D),
    surfaceContainer = Color(0xFF1F1F22),
)

fun words(bn: Boolean) = GhuriChatWords(
    title = "Ghuri AI",
    subtitle = "Rahim Auto Works",
    emptyText = if (bn) "কাজ, পার্টস, কাস্টমার আর ইনভয়েস নিয়ে জিজ্ঞেস করুন।" else "Ask about jobs, parts, customers and invoices.",
    starters = if (bn) {
        listOf(
            Starter("আজ কোন কাজগুলো এখনো খোলা?", Icons.Outlined.Build),
            Starter("কোন পার্টস কমে যাচ্ছে?", Icons.Outlined.Inventory2),
            Starter("এই মাসের বাকি ইনভয়েস", Icons.AutoMirrored.Outlined.ReceiptLong),
            Starter("একজন কাস্টমারের সার্ভিস বুক করুন", Icons.Outlined.DirectionsCar),
        )
    } else {
        listOf(
            Starter("Which jobs are still open today?", Icons.Outlined.Build),
            Starter("Which parts are running low?", Icons.Outlined.Inventory2),
            Starter("Unpaid invoices this month", Icons.AutoMirrored.Outlined.ReceiptLong),
            Starter("Book a service for a customer", Icons.Outlined.DirectionsCar),
        )
    },
)

/** A frame: its state and the title the conversation list gave it. */
data class Frame(val name: String, val state: ChatState, val title: String? = null)

private fun user(id: String, text: String) = ChatMessage(id, Role.User, listOf(TextPart("$id-t", text)))

private fun tool(
    id: String,
    name: String,
    title: String,
    state: ToolState,
    input: Map<String, String> = emptyMap(),
    output: kotlinx.serialization.json.JsonElement? = null,
    approvalId: String? = null,
) = ToolPart(
    toolCallId = id,
    toolName = name,
    title = title,
    input = buildJsonObject { input.forEach { (k, v) -> put(k, v) } },
    state = state,
    output = output,
    approvalId = approvalId,
)

private fun items(n: Int) = JsonArray(List(n) { buildJsonObject { put("id", it) } })

object Fixtures {
    val limits = AttachmentLimits(AttachmentDefaults.accept, 10, AttachmentDefaults.MAX_BYTES, AttachmentDefaults.MAX_EDGE)

    /** A1: empty, with the app's starters. */
    val empty = Frame("A1_empty", ChatState(canAttach = true))

    /** A2: a reply streaming, with tool steps. */
    val streaming = Frame(
        "A2_streaming",
        ChatState(
            status = ChatStatus.Streaming,
            conversationId = "c-axio",
            canAttach = true,
            messages = listOf(
                user("u1", "Ga-12-3456 er job card ta dekhao, brake pad stock ache?"),
                ChatMessage(
                    "a1",
                    Role.Assistant,
                    listOf(
                        tool("t1", "find_job_card", "Find job card", ToolState.Done, mapOf("plate" to "Ga-12-3456"), buildJsonObject { put("id", 1042) }),
                        tool("t2", "check_part_stock", "Check part stock", ToolState.Done, mapOf("query" to "brake pad"), items(2)),
                        tool("t3", "list_job_services", "List services on the job", ToolState.Running, mapOf("job" to "1042")),
                        TextPart(
                            "a1-t",
                            "Job #1042, Toyota Axio (Dhaka Metro Ga-12-3456), is open: front brake pads and an oil change.\n\n" +
                                "- **Bosch BP-220**: 3 sets in stock\n- Akebono AN-6: none left, the next",
                        ),
                    ),
                ),
            ),
        ),
        title = "Brake pads for Axio",
    )

    val addPart = PendingApproval(
        approvalId = "ap1",
        toolCallId = "t5",
        toolName = "add_part_to_job",
        title = "Add part to job",
        input = buildJsonObject {
            put("job", 1042)
            put("part", "BP-220")
            put("quantity", 1)
        },
        preview = ChangePreview(
            summary = "Add Bosch BP-220 to job #1042",
            changes = listOf(
                ChangePreview.Change("Job", next = "#1042 · Toyota Axio Ga-12-3456"),
                ChangePreview.Change("Part", next = "Bosch BP-220 front brake pads"),
                ChangePreview.Change("Quantity", next = "1 set · Tk 3,200"),
                ChangePreview.Change("Stock", current = "3", next = "2"),
            ),
        ),
        allowable = true,
    )

    /** A3: one change to confirm (drawn dark in the mockup). */
    val confirmOne = Frame(
        "A3_confirm_one",
        ChatState(
            status = ChatStatus.AwaitingApproval,
            conversationId = "c-axio",
            canAttach = true,
            messages = listOf(
                user("u1", "Job 1042 e Bosch brake pad add koro, 1 set"),
                ChatMessage(
                    "a1",
                    Role.Assistant,
                    listOf(
                        tool("t4", "check_part_stock", "Check part stock", ToolState.Done, mapOf("query" to "BP-220"), items(1)),
                        TextPart("a1-t", "I'll add one set of Bosch BP-220 front brake pads to job #1042."),
                        tool("t5", "add_part_to_job", "Add part to job", ToolState.AwaitingApproval, approvalId = "ap1"),
                    ),
                ),
            ),
            pendingApprovals = listOf(addPart),
        ),
        title = "Brake pads for Axio",
    )

    private val cars = listOf("Axio", "Corolla", "Premio", "Allion", "Fielder", "Noah", "Hiace", "Civic", "Vezel")

    val manyApprovals: List<PendingApproval> =
        List(18) { i ->
            PendingApproval(
                approvalId = "price-$i",
                toolCallId = "tp-$i",
                toolName = "update_service_price",
                title = "Update service price",
                input = buildJsonObject {
                    put("job", 1042 + i * 3)
                    put("price", 520)
                },
                preview = ChangePreview(
                    "Job #${1042 + i * 3} · ${cars[i % cars.size]}",
                    listOf(ChangePreview.Change("Oil filter", current = "Tk 450", next = "520")),
                ),
            )
        } + List(5) { i ->
            PendingApproval(
                approvalId = "stock-$i",
                toolCallId = "ts-$i",
                toolName = "adjust_part_stock",
                title = "Adjust part stock",
                input = buildJsonObject { put("delta", -1) },
                preview = ChangePreview(
                    listOf("Oil filter · shelf B2", "Oil filter · shelf B3", "Oil filter · shelf C1", "Oil filter · van", "Oil filter · front desk")[i],
                    listOf(ChangePreview.Change("Stock", current = "now ${6 - i}", next = "${5 - i}")),
                ),
            )
        }

    /** A4: many changes, folded into the compact list. */
    val confirmMany = Frame(
        "A4_confirm_many",
        ChatState(
            status = ChatStatus.AwaitingApproval,
            conversationId = "c-oil",
            canAttach = true,
            messages = listOf(
                user("u1", "Sob open job e oil filter 450 theke 520 koro, ar stock theke kete nao"),
                ChatMessage(
                    "a1",
                    Role.Assistant,
                    listOf(TextPart("a1-t", "18 open jobs have an oil filter. I'll set it to Tk 520 on each and take 5 filters out of stock.")),
                ),
            ),
            pendingApprovals = manyApprovals,
        ),
        title = "New oil filter price",
    )

    /** A5: photos attached and sent (Bangla in the mockup), with one uploading and one failed. */
    val photos = Frame(
        "A5_photos",
        ChatState(
            status = ChatStatus.Idle,
            conversationId = "c-bumper",
            canAttach = true,
            messages = listOf(
                ChatMessage(
                    "u1",
                    Role.User,
                    listOf(
                        AttachmentsPart(
                            "u1-p",
                            listOf(
                                Attachment("photo/1", "front.jpg", "image/jpeg", 300_000, 1600, 1200),
                                Attachment("photo/2", "side.jpg", "image/jpeg", 280_000, 1600, 1200),
                            ),
                        ),
                        TextPart("u1-t", "এই গাড়ির সামনের বাম্পার ভাঙা, জব কার্ডে নোট করো"),
                    ),
                ),
                ChatMessage(
                    "a1",
                    Role.Assistant,
                    listOf(
                        tool("t1", "find_job_card", "Find job card", ToolState.Done, mapOf("plate" to "Ga-12-3456"), buildJsonObject { put("id", 1042) }),
                        TextPart("a1-t", "দুটি ছবি পেয়েছি। জব #১০৪২-এ সামনের বাম্পারের ক্ষতির নোট আর ছবি দুটি যোগ করব, আপনার অনুমতি নিয়ে।"),
                    ),
                ),
            ),
            uploads = listOf(
                Upload("up1", "door.jpg", "image/jpeg", 250_000, UploadStatus.Ready, 1.0, attachment = Attachment("photo/3", "door.jpg", "image/jpeg")),
                Upload("up2", "door2.jpg", "image/jpeg", 250_000, UploadStatus.Uploading, 0.4),
                Upload("up3", "door3.jpg", "image/jpeg", 250_000, UploadStatus.Failed, 0.0, error = UploadError.Upload),
            ),
        ),
        title = "বাম্পারের ক্ষতি",
    )

    /** A6, first half: busy, with Try again. */
    val busy = Frame(
        "A6_busy",
        ChatState(
            conversationId = "c-invoices",
            canAttach = true,
            messages = listOf(user("u1", "Unpaid invoices this month"), ChatMessage("a1", Role.Assistant, emptyList())),
            problem = Problem(ProblemCode.Busy),
        ),
        title = "Unpaid invoices",
    )

    /** A6, second half: refused, with New conversation. */
    val refused = Frame(
        "A6_refused",
        ChatState(
            conversationId = "c-invoices",
            canAttach = true,
            messages = listOf(user("u1", "Puro maser sob job card er full detail ek sathe dao"), ChatMessage("a1", Role.Assistant, emptyList())),
            problem = Problem(ProblemCode.Refused),
        ),
        title = "Unpaid invoices",
    )

    /** A7: the conversation is full; continue in a new one. */
    val full = Frame(
        "A7_full",
        ChatState(
            conversationId = "c-service",
            canAttach = true,
            full = true,
            problem = Problem(ProblemCode.ConversationFull),
            messages = listOf(
                user("u1", "Ebar baki 12 ta gari r reminder pathao"),
                ChatMessage(
                    "a1",
                    Role.Assistant,
                    List(24) { i -> tool("r$i", "send_service_reminder", "Send service reminder", ToolState.Done, mapOf("customer" to "C-$i")) } +
                        TextPart("a1-t", "Done: reminders went to all 24 customers due this month."),
                ),
            ),
        ),
        title = "Monthly service check",
    )

    /** Not drawn in the mockups: the problems the task names, and the allowance bar. */
    val signedOut = Frame("X_signed_out", ChatState(problem = Problem(ProblemCode.SignedOut)))
    val paused = Frame(
        "X_paused",
        ChatState(
            conversationId = "c-axio",
            paused = true,
            problem = Problem(ProblemCode.Paused),
            messages = listOf(user("u1", "Which parts are running low?"), ChatMessage("a1", Role.Assistant, emptyList())),
        ),
        title = "Parts running low",
    )
    val offline = Frame(
        "X_offline",
        ChatState(
            conversationId = "c-axio",
            messages = listOf(user("u1", "Which parts are running low?"), ChatMessage("a1", Role.Assistant, emptyList())),
            problem = Problem(ProblemCode.Unavailable),
        ),
        title = "Parts running low",
    )
    val throttled = Frame(
        "X_throttled",
        ChatState(
            conversationId = "c-axio",
            messages = listOf(user("u1", "Which parts are running low?")),
            problem = Problem(ProblemCode.Throttled, retryAfter = 20),
        ),
        title = "Parts running low",
    )
    val allowed = Frame(
        "X_allowed",
        ChatState(
            conversationId = "c-axio",
            messages = listOf(
                user("u1", "Add one more set to job 1045 too"),
                ChatMessage(
                    "a1",
                    Role.Assistant,
                    listOf(
                        ToolPart("t9", "add_part_to_job", "Add part to job", state = ToolState.Done, allowed = true),
                        TextPart("a1-t", "Added one set of **Bosch BP-220** to job #1045. Stock is now 1."),
                    ),
                ),
            ),
            allowances = listOf(Allowance("add_part_to_job", "Add part to job", "2026-11-29T03:40:00Z", "2026-11-29T04:40:00Z")),
        ),
        title = "Brake pads for Axio",
    )
    val continued = Frame(
        "X_continued",
        ChatState(
            conversationId = "c-service-2",
            continuedFrom = ContinuedFrom("c-service", "Monthly service check"),
            handover = "<handover>\nThis conversation continues an earlier one.\n\n" +
                "Summary, written by the assistant at the end of that conversation:\n" +
                "- Reminders sent to 24 customers due this month.\n- 12 cars still need a reminder.\n</handover>",
        ),
        title = "Monthly service check",
    )

    // Model switching: design/model-switching-2-chat.png in ghuri-ai, frames 1 and 3.
    private val switchLine = ChatNotice("n1", ChatNoticeKind.ModelSwitch, at = 0, toolName = "theme_code_guide")

    /** The work moved to a stronger model; the steps after it are the new model's. */
    val switched = Frame(
        "M1_switched",
        ChatState(
            status = ChatStatus.Streaming,
            conversationId = "c-design",
            messages = listOf(
                user("u1", "Make my home page look more premium for Eid"),
                ChatMessage(
                    "a1",
                    Role.Assistant,
                    listOf(
                        tool("g1", "theme_code_guide", "Read the design guide", ToolState.Done),
                        tool("w1", "theme_files_write", "Write the new home page", ToolState.Running),
                    ),
                    notices = listOf(switchLine),
                ),
            ),
        ),
        title = "Eid home page",
    )

    /** Just switched: the line is the last thing in the reply, in place of "Working…". */
    val justSwitched = Frame(
        "M2_just_switched",
        switched.state.copy(
            messages = listOf(
                switched.state.messages.first(),
                ChatMessage("a1", Role.Assistant, listOf(TextPart("a1-t", "I'll give it a calmer, richer look.")), listOf(switchLine.copy(at = 1))),
            ),
        ),
        title = "Eid home page",
    )

    /** The month's limit: a plain note, and the work goes on. */
    val limit = Frame(
        "M3_limit",
        ChatState(
            status = ChatStatus.Streaming,
            conversationId = "c-design",
            messages = listOf(
                user("u1", "Now change the header too"),
                ChatMessage(
                    "a1",
                    Role.Assistant,
                    listOf(tool("w2", "theme_update_section", "Change the header", ToolState.Running)),
                    notices = listOf(ChatNotice("n2", ChatNoticeKind.ModelLimit, at = 0, resetsAt = "2027-01-01T00:00:00.000Z")),
                ),
            ),
        ),
        title = "Eid home page",
    )

    /** Every frame, in the mockups' order. */
    val all = listOf(empty, streaming, confirmOne, confirmMany, photos, busy, refused, full, signedOut, paused, offline, throttled, allowed, continued)

    /** A8: the conversation list (29 Nov 2026 in Dhaka). */
    val conversations = ConversationList(
        count = 7,
        results = listOf(
            ConversationSummary("c-axio", "Brake pads for Axio", "2026-11-29T03:30:00Z", "2026-11-29T03:41:00Z"),
            ConversationSummary("c-bumper", "বাম্পারের ক্ষতি", "2026-11-29T03:00:00Z", "2026-11-29T03:12:00Z"),
            ConversationSummary("c-service-2", "Monthly service check", "2026-11-29T02:45:00Z", "2026-11-29T02:50:00Z", continuedFrom = "c-service"),
            ConversationSummary("c-service", "Monthly service check", "2026-11-28T10:00:00Z", "2026-11-29T02:31:00Z", continuedIn = "c-service-2"),
            ConversationSummary("c-oil", "New oil filter price", "2026-11-28T12:00:00Z", "2026-11-28T12:05:00Z"),
            ConversationSummary("c-invoices", "Unpaid invoices", "2026-11-27T15:00:00Z", "2026-11-27T15:40:00Z"),
            ConversationSummary("c-corolla", "Book Corolla for Saturday", "2026-11-26T05:00:00Z", "2026-11-26T05:20:00Z"),
        ),
    )

    /** A page whose body is HTML (a store's `pages_update`): its words on the card, the tags only in the exact values. */
    val pageBody = PendingApproval(
        approvalId = "ap-page",
        toolCallId = "t-page",
        toolName = "pages_update",
        title = "Update page",
        input = buildJsonObject {
            put("slug", "contact")
            put("title", "Contact us")
            put(
                "body",
                "<h2>Visit the workshop</h2><p>Open Sat&ndash;Thu, 10&nbsp;am to 8 pm. Questions? Message us on " +
                    "<b>WhatsApp</b>,<br/>and call <mark data-check>your phone number</mark>.</p>",
            )
        },
    )

    val confirmPage = Frame(
        "X_confirm_page",
        ChatState(
            status = ChatStatus.AwaitingApproval,
            conversationId = "c-site",
            canAttach = true,
            messages = listOf(
                user("u1", "Contact page e WhatsApp er kotha likho"),
                ChatMessage(
                    "a1",
                    Role.Assistant,
                    listOf(
                        TextPart("a1-t", "Here is the new contact page. It needs your OK."),
                        tool("t-page", "pages_update", "Update page", ToolState.AwaitingApproval, approvalId = "ap-page"),
                    ),
                ),
            ),
            pendingApprovals = listOf(pageBody),
        ),
        title = "Website changes",
    )

    /** What the user pointed at on the app's page (a preview beside the chat). */
    private val heading = PageSelection(
        label = "Heading “Brake service” · Hero.tsx",
        source = SourcePlace("app/sections/Hero.tsx", 12),
        tag = "h1",
        text = "Brake service",
        page = "/",
    )
    private val bookButton = PageSelection(label = "Button “Book a service” · ServiceCard.tsx", tag = "button")
    private val photo = PageSelection(label = "Image “Workshop front” · Gallery.tsx", tag = "img")
    private val pointedAt = listOf(
        user("u1", "Ei heading ta aro boro koro").let { it.copy(parts = listOf(SelectionsPart("u1-s", listOf(heading))) + it.parts) },
        ChatMessage(
            "a1",
            Role.Assistant,
            listOf(TextPart("a1-t", "I made the heading “Brake service” one size bigger on the draft. Have a look at the preview.")),
        ),
    )

    /** Selections waiting above the composer, and a sent message that pointed at one. */
    val selections = Frame(
        "A9_selections",
        ChatState(
            conversationId = "c-site",
            canAttach = true,
            canSelect = true,
            messages = pointedAt,
            selections = listOf(ComposerSelection("s1", bookButton), ComposerSelection("s2", photo)),
        ),
        title = "Website changes",
    )

    /** An opened conversation that cannot take them: the notice, with New conversation. */
    val selectionsBlocked = Frame(
        "X_selections_blocked",
        ChatState(
            conversationId = "c-invoices",
            canAttach = true,
            canSelect = false,
            messages = listOf(user("u1", "Unpaid invoices this month"), ChatMessage("a1", Role.Assistant, listOf(TextPart("a1-t", "Three are unpaid: #1042, #1047 and #1051.")))),
            selections = listOf(ComposerSelection("s1", bookButton)),
        ),
        title = "Unpaid invoices",
    )

    /** Ghuri AI did not take them: nothing was sent, the chips are back. */
    val selectionsRefused = Frame(
        "X_selections_refused",
        ChatState(
            conversationId = "c-site",
            canAttach = true,
            canSelect = false,
            messages = pointedAt,
            selections = listOf(ComposerSelection("s1", bookButton)),
            problem = Problem(ProblemCode.SelectionsRefused, message = "This conversation does not take selections from the page."),
        ),
        title = "Website changes",
    )

    /** 10:00 on 29 Nov 2026 in Dhaka. */
    const val NOW: Long = 1_795_924_800_000L
}

/** Records what the screen asked for. */
class FakeActions(
    private val conversations: ConversationList = Fixtures.conversations,
    private val photos: Boolean = true,
) : GhuriChatActions {
    val calls = mutableListOf<String>()
    val decisions = mutableListOf<List<Decision>>()

    override fun send(text: String) { calls += "send:$text" }
    override fun decide(decisions: List<Decision>) {
        calls += "decide"
        this.decisions += decisions
    }
    override fun approveAll(allowForConversation: Boolean) { calls += "approveAll:$allowForConversation" }
    override fun rejectAll() { calls += "rejectAll" }
    override fun revokeAllowance(toolName: String) { calls += "revoke:$toolName" }
    override fun stop() { calls += "stop" }
    override fun retry() { calls += "retry" }
    override fun dismissProblem() { calls += "dismiss" }
    override fun reload() { calls += "reload" }
    override fun resumeAfterPause() { calls += "resume" }
    override fun newConversation() { calls += "new" }
    override fun continueConversation() { calls += "continue" }
    override fun openConversation(id: String) { calls += "open:$id" }
    override suspend fun listConversations(limit: Int, offset: Int): ConversationList {
        calls += "list:$offset"
        return conversations
    }
    override suspend fun addPhotos(photos: List<PhotoSource>): List<String> = photos.indices.map { "p$it" }
    override fun removeUpload(id: String) { calls += "remove:$id" }
    override fun retryUpload(id: String) { calls += "retryUpload:$id" }
    override fun attachmentLimits(): AttachmentLimits? = if (photos) Fixtures.limits else null
    override fun removeSelection(id: String) { calls += "removeSelection:$id" }
}
