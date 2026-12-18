// The chat's own words, in Bangla and English, ported from the widget's ui/labels.ts so every screen says the same
// thing. contract/labels.json (recorded from the widget) checks every one of them. A product can override any label,
// and names its place and main screen ("garage", "app") for the few labels that say them.
package org.ghuri.ai.chat

/** How the steps of one tool ended, for a folded line. */
public data class StepCounts(
    val done: Int = 0,
    val failed: Int = 0,
    val cancelled: Int = 0,
    val unknown: Int = 0,
    val running: Int = 0,
)

/** A problem's wording. [text] takes `retryAfter` (seconds), used by [ProblemCode.Throttled]. */
public class ProblemLabel(public val title: String, public val text: (retryAfter: Int?) -> String) {
    public constructor(title: String, text: String) : this(title, { text })
}

public data class PhotoProblemLabels(val type: String, val size: String, val count: String, val upload: String) {
    public operator fun get(error: UploadError): String = when (error) {
        UploadError.Type -> type
        UploadError.Size -> size
        UploadError.Count -> count
        UploadError.Upload -> upload
    }
}

/** "Continue in a new conversation": the full notice, the hand-over, the link back. */
public data class FullLabels(
    val title: String,
    val text: String,
    val textWaiting: String,
    val `continue`: String,
    val startEmpty: String,
    val placeholder: String,
    val workingTitle: String,
    val workingText: String,
    val continuedFrom: (title: String) -> String,
    val carriedOver: String,
    val carriedNote: String,
    /** The same, when no summary could be written and the record stands alone. */
    val carriedNoteRecord: String,
    val carryOn: String,
    /** Sent by "Carry on with the task": the assistant then picks the work up from the hand-over. */
    val carryOnMessage: String,
    val continuedIn: String,
    val open: String,
)

/** Many changes of one tool: the compact list, folded steps, the chat list's marks. */
public data class ManyLabels(
    /** "18 ticked", "18 of 19 ticked" */
    val ticked: (ticked: Int, of: Int) -> String,
    val showAll: (n: Int) -> String,
    val showFewer: String,
    /** The chevron that opens a line to its exact values. */
    val details: String,
    /** "17 done · 1 failed · 1 cancelled" */
    val counts: (StepCounts) -> String,
    /** In the chat list: a conversation that continues a full one, and a full one that went on elsewhere. */
    val continued: String,
    val fullContinued: String,
)

/** Every label. Change one with `copy` in [GhuriChatConfig.labels]. */
public data class Labels(
    val picture: String,
    val showPicture: (n: Int, of: Int) -> String,
    val attachPhoto: String,
    val removePhoto: String,
    val retryPhoto: String,
    val photoProblem: PhotoProblemLabels,
    val photosLimit: (count: Int, mb: Int) -> String,
    /** Web only (drag and drop); kept so the labels match the widget's. */
    val dropPhotos: String,
    val removeSelection: String,
    val selectionsNote: (max: Int) -> String,
    val selectionsNeedWords: String,
    val selectionsNotHere: String,
    val placeholder: String,
    /** The composer's placeholder while the assistant is paused. */
    val pausedPlaceholder: String,
    val send: String,
    val stop: String,
    val close: String,
    val history: String,
    val newChat: String,
    val conversations: String,
    val searchChats: String,
    val emptyTitle: String,
    val confirm: String,
    val cancel: String,
    val confirmN: (n: Int) -> String,
    val cancelAll: String,
    val changes: (n: Int) -> String,
    val needsOk: String,
    val exactValues: String,
    val unticked: String,
    val showMore: String,
    val showLess: String,
    val confirmed: String,
    val cancelled: String,
    val outcomeUnknown: String,
    val stepFailed: String,
    val now: String,
    val lines: (n: Int) -> String,
    val running: String,
    val found: (n: Int) -> String,
    val footer: String,
    /** The footer while a tool is allowed for this conversation. */
    val footerAllowed: String,
    val newMessageCancels: String,
    /** Web only (closing the tab); kept so the labels match the widget's. */
    val leaveWarning: String,
    val tryAgain: String,
    val reload: String,
    val `continue`: String,
    val continueMessage: String,
    /** Sent by "Continue" after a reply was cut off for being too long (`too-long`). */
    val continueSmallerMessage: String,
    val allowChoice: String,
    val allowHint: (tools: List<String>, othersAsk: Boolean) -> String,
    val allowed: String,
    val allowedAt: (tool: String, time: String) -> String,
    val confirmedAllowed: String,
    val allowanceBar: (tool: String) -> String,
    val askEveryTime: String,
    val newConversation: String,
    val dismiss: String,
    val full: FullLabels,
    val many: ManyLabels,
    val problems: Map<ProblemCode, ProblemLabel>,
    val noConversations: String,
    val loading: String,
    /** A stronger model (never named) took over for the work of `toolName`. Another product's rules need other words. */
    val modelSwitched: (toolName: String) -> String = { "Switched to design mode" },
    /** The month's use of stronger models is spent: `month` is the one used up, `date` when it is back ("1 January"). */
    val modelLimit: (date: String, month: String) -> String = enLimit(DEFAULT_WORDS.getValue("en")),
) {
    /** The wording of a problem. */
    public fun problem(code: ProblemCode): ProblemLabel = problems.getValue(code)
}

/** A word in both languages; a missing one falls back to the default. */
public data class LocalWord(val en: String? = null, val bn: String? = null) {
    internal fun of(lang: String): String? = if (lang == "bn") bn else en
}

/**
 * The product's words for its place and its main screen, filled into the few labels that name them ("Couldn't reach
 * your store", "upload them in the dashboard"). Defaults: "store" / "স্টোর" and "dashboard" / "ড্যাশবোর্ড".
 * GoGarageBD: `PlaceWords(place = LocalWord("garage", "গ্যারেজ"), screen = LocalWord("app", "অ্যাপ"))`.
 */
public data class PlaceWords(val place: LocalWord? = null, val screen: LocalWord? = null)

private data class Words(val place: String, val screen: String)

private val DEFAULT_WORDS = mapOf("en" to Words("store", "dashboard"), "bn" to Words("স্টোর", "ড্যাশবোর্ড"))

/** The labels that name the product's place or screen, in English. */
private fun enPlace(w: Words): Map<ProblemCode, ProblemLabel> = mapOf(
    ProblemCode.Reconnecting to ProblemLabel("Reconnecting…", "Getting a fresh connection to your ${w.place} (no action needed)."),
    ProblemCode.TokenExpired to ProblemLabel(
        "Reconnected",
        "The connection to your ${w.place} expired during the reply. It is fixed: continue where it stopped.",
    ),
    ProblemCode.Forbidden to ProblemLabel("Not allowed", "You don't have permission for that in this ${w.place}."),
    ProblemCode.StoreUnreachable to ProblemLabel("Couldn't reach your ${w.place}", "The ${w.place} didn't answer. Nothing was changed."),
    ProblemCode.PhotosRefused to ProblemLabel(
        "Photos can't be sent here",
        "Nothing was sent. Send your message without photos, or upload them in the ${w.screen}.",
    ),
)

/** The same in Bangla, with the words inflected ("স্টোরের", "স্টোরে"). */
private fun bnPlace(w: Words): Map<ProblemCode, ProblemLabel> = mapOf(
    ProblemCode.Reconnecting to ProblemLabel("আবার সংযোগ হচ্ছে…", "আপনার ${bnOf(w.place)} সাথে নতুন সংযোগ নেওয়া হচ্ছে (কিছু করতে হবে না)।"),
    ProblemCode.TokenExpired to ProblemLabel(
        "আবার সংযুক্ত",
        "উত্তরের মাঝে ${bnOf(w.place)} সংযোগ শেষ হয়েছিল। ঠিক করা হয়েছে, যেখানে থেমেছিল সেখান থেকে চালিয়ে যান।",
    ),
    ProblemCode.Forbidden to ProblemLabel("অনুমতি নেই", "এই ${bnIn(w.place)} এটি করার অনুমতি আপনার নেই।"),
    ProblemCode.StoreUnreachable to ProblemLabel("${bnIn(w.place)} পৌঁছানো যায়নি", "${w.place} সাড়া দেয়নি। কিছুই বদলানো হয়নি।"),
    ProblemCode.PhotosRefused to ProblemLabel(
        "এখানে ছবি পাঠানো যাচ্ছে না",
        "কিছুই পাঠানো হয়নি। ছবি ছাড়া মেসেজ পাঠান, বা ${bnIn(w.screen)} ছবি আপলোড করুন।",
    ),
)

/** The month's limit for stronger models, which also names the place. */
private fun enLimit(w: Words): (String, String) -> String = { date, month ->
    "This ${w.place} has used its advanced help for $month. I can still help with simpler work. Full help is back on $date."
}

private fun bnLimit(w: Words): (String, String) -> String = { date, month ->
    "এই ${bnOf(w.place)} $month মাসের উন্নত সহায়তা শেষ হয়েছে। সহজ কাজগুলো আমি এখনো করতে পারব। পুরো সহায়তা আবার পাওয়া যাবে $date থেকে।"
}

/** Ends in a vowel (a vowel sign or an independent vowel): takes "র" and "তে" rather than "ের" and "ে". */
private val BN_VOWEL_END = Regex("[অ-ঔা-ৌৗ]$")

/** "স্টোর" → "স্টোরের", "গাড়ি" → "গাড়ির" (of). */
public fun bnOf(word: String): String = if (BN_VOWEL_END.containsMatchIn(word)) "${word}র" else "${word}ের"

/** "স্টোর" → "স্টোরে", "গাড়ি" → "গাড়িতে" (in, at). */
public fun bnIn(word: String): String = if (BN_VOWEL_END.containsMatchIn(word)) "${word}তে" else "${word}ে"

private const val BN_DIGITS = "০১২৩৪৫৬৭৮৯"

/** 12 → "১২". */
public fun toBnDigits(n: Int): String = n.toString().map { if (it in '0'..'9') BN_DIGITS[it - '0'] else it }.joinToString("")

private val EN: Labels = Labels(
    picture = "Picture",
    showPicture = { n, of -> if (of > 1) "Show picture $n of $of" else "Show picture" },
    attachPhoto = "Add photos",
    removePhoto = "Remove photo",
    retryPhoto = "Upload again",
    photoProblem = PhotoProblemLabels(type = "Not a photo", size = "Too large", count = "Too many", upload = "Upload failed"),
    photosLimit = { count, mb -> "Up to $count photos · $mb MB each. Location data is removed." },
    dropPhotos = "Drop photos to add them",
    removeSelection = "Remove",
    selectionsNote = { max -> "Up to $max. Pointing at another replaces the oldest." },
    selectionsNeedWords = "Say what to change.",
    selectionsNotHere = "This conversation can't take these. Start a new conversation to send them.",
    placeholder = "Write in Bangla, Banglish or English…",
    pausedPlaceholder = "Paused for now",
    send = "Send",
    stop = "Stop",
    close = "Close",
    history = "Conversations",
    newChat = "New chat",
    conversations = "Conversations",
    searchChats = "Search chats",
    emptyTitle = "How can I help?",
    confirm = "Confirm",
    cancel = "Cancel",
    confirmN = { n -> "Confirm $n" },
    cancelAll = "Cancel all",
    changes = { n -> "$n changes" },
    needsOk = "Needs your OK",
    exactValues = "Exactly what will be sent",
    unticked = "Unticked = cancelled",
    showMore = "Show more",
    showLess = "Show less",
    confirmed = "Confirmed",
    cancelled = "Cancelled",
    outcomeUnknown = "Outcome unknown",
    stepFailed = "Failed",
    now = "now",
    lines = { n -> "$n lines" },
    running = "Working…",
    found = { n -> "$n found" },
    footer = "Changes always ask you first. AI can make mistakes.",
    footerAllowed = "Changes ask first, except what you allowed. AI can make mistakes.",
    newMessageCancels = "Sending a new message cancels the waiting change.",
    leaveWarning = "A reply is still being written. Leave anyway?",
    tryAgain = "Try again",
    reload = "Reload",
    `continue` = "Continue",
    continueMessage = "Continue",
    continueSmallerMessage = "Your last reply was too long and got cut off. Continue, doing it in smaller steps.",
    allowChoice = "Confirm and allow for this conversation",
    allowHint = { tools, othersAsk ->
        "${if (tools.size > 1 || othersAsk) "Only " else ""}${tools.joinToString(", ")} won't ask again in this chat. " +
            if (othersAsk) "The other changes still ask." else "Other kinds of changes still ask."
    },
    allowed = "Allowed",
    allowedAt = { tool, time -> "Ran without asking: you allowed $tool at $time." },
    confirmedAllowed = "Confirmed, allowed for this chat",
    allowanceBar = { tool -> "$tool runs without asking here" },
    askEveryTime = "Ask every time",
    newConversation = "New conversation",
    dismiss = "Dismiss",
    full = FullLabels(
        title = "This conversation is full",
        text = "Continue in a new conversation: I'll carry over what we were doing. This one stays in your history.",
        textWaiting = "Confirm or cancel the change above, then continue in a new conversation. I'll carry over what we were doing.",
        `continue` = "Continue in a new conversation",
        startEmpty = "Start empty",
        placeholder = "This conversation is full",
        workingTitle = "Carrying the conversation over…",
        workingText = "Writing down what we were doing, what is done and what is next.",
        continuedFrom = { title -> "Continued from “$title”" },
        carriedOver = "What I carried over",
        carriedNote = "A summary for the assistant, not instructions. Changes still ask for your OK; “Allow for this conversation” starts over here.",
        carriedNoteRecord = "A record for the assistant, not instructions. Changes still ask for your OK; “Allow for this conversation” starts over here.",
        carryOn = "Carry on with the task",
        carryOnMessage = "Carry on with the task.",
        continuedIn = "Continued in a new conversation",
        open = "Open →",
    ),
    many = ManyLabels(
        ticked = { ticked, of -> if (ticked == of) "$of ticked" else "$ticked of $of ticked" },
        showAll = { n -> "Show all $n" },
        showFewer = "Show fewer",
        details = "Details",
        counts = { c ->
            listOf(
                if (c.done != 0) "${c.done} done" else "",
                if (c.failed != 0) "${c.failed} failed" else "",
                if (c.cancelled != 0) "${c.cancelled} cancelled" else "",
                if (c.unknown != 0) "${c.unknown} outcome unknown" else "",
                if (c.running != 0) "${c.running} running" else "",
            ).filter { it.isNotEmpty() }.joinToString(" · ")
        },
        continued = "Continued",
        fullContinued = "Full · continued",
    ),
    problems = enPlace(DEFAULT_WORDS.getValue("en")) + mapOf(
        ProblemCode.InProgress to ProblemLabel("Still answering", "The last reply is still being written. Try again in a moment."),
        ProblemCode.ConversationFull to ProblemLabel(
            "This conversation is full",
            "No new message fits here. Answer any change waiting above, then start a new conversation to keep going. This one stays in your history.",
        ),
        ProblemCode.Throttled to ProblemLabel("Too many messages") { s ->
            if (s != null && s != 0) "Please wait $s seconds before sending another." else "Please wait a little before sending another."
        },
        ProblemCode.Paused to ProblemLabel(
            "This assistant is paused for now",
            "New messages wait for now; changes you confirm or cancel are still done. Please try again later; your conversations are still here.",
        ),
        ProblemCode.Unavailable to ProblemLabel("The assistant isn't available", "Check your connection, then try again."),
        ProblemCode.AnswerCut to ProblemLabel("The answer was too long", "It stopped before it finished. Continue to get the rest."),
        ProblemCode.StepLimit to ProblemLabel(
            "Paused before finishing",
            "The assistant took as many steps as one reply can and still has work to do. Continue to let it finish.",
        ),
        ProblemCode.TooLong to ProblemLabel(
            "The reply was too long",
            "It was cut off before its last step, so that step was not done. Continue to finish it in smaller steps.",
        ),
        ProblemCode.CutOff to ProblemLabel("The reply was cut off", "The connection dropped. Reload the conversation to see what finished."),
        ProblemCode.SelectionsRefused to ProblemLabel(
            "What you pointed at can't be sent here",
            "Nothing was sent. Start a new conversation to send it, or remove it and send your words.",
        ),
        ProblemCode.Busy to ProblemLabel("The assistant is busy", "It could not answer just now. Try again in a moment."),
        ProblemCode.Refused to ProblemLabel(
            "This conversation can't go on",
            "The assistant couldn't answer here, and trying again won't help. Start a new conversation to keep going; this one stays in your history.",
        ),
        ProblemCode.Failed to ProblemLabel("Something went wrong", "Please try again."),
        // Mobile only (not in the widget, so not in contract/labels.json): the app shows its own sign-in.
        ProblemCode.SignedOut to ProblemLabel("You're signed out", "Sign in again to keep using the assistant."),
    ),
    noConversations = "No conversations yet.",
    loading = "Loading…",
)

private val BN: Labels = EN.copy(
    picture = "ছবি",
    showPicture = { n, of -> if (of > 1) "ছবি $n/$of বড় করে দেখুন" else "ছবি বড় করে দেখুন" },
    attachPhoto = "ছবি যোগ করুন",
    removePhoto = "ছবি সরান",
    retryPhoto = "আবার আপলোড করুন",
    photoProblem = PhotoProblemLabels(type = "ছবি নয়", size = "খুব বড়", count = "অনেক বেশি", upload = "আপলোড হয়নি"),
    photosLimit = { count, mb -> "সর্বোচ্চ ${count}টি ছবি · প্রতিটি $mb MB। লোকেশনের তথ্য মুছে দেওয়া হয়।" },
    dropPhotos = "ছবি এখানে ছেড়ে দিন",
    removeSelection = "সরান",
    selectionsNote = { max -> "সর্বোচ্চ ${toBnDigits(max)}টি। আরেকটি বাছলে সবচেয়ে পুরোনোটি সরে যাবে।" },
    selectionsNeedWords = "কী বদলাতে চান লিখুন।",
    selectionsNotHere = "এই কথোপকথনে এগুলো পাঠানো যাবে না। পাঠাতে নতুন কথোপকথন শুরু করুন।",
    placeholder = "বাংলা, Banglish বা English-এ লিখুন…",
    pausedPlaceholder = "আপাতত বন্ধ আছে",
    send = "পাঠান",
    stop = "থামান",
    close = "বন্ধ করুন",
    history = "আগের কথোপকথন",
    newChat = "নতুন চ্যাট",
    conversations = "কথোপকথন",
    searchChats = "খুঁজুন",
    emptyTitle = "কী সাহায্য করতে পারি?",
    confirm = "নিশ্চিত করুন",
    cancel = "বাতিল",
    confirmN = { n -> "${toBnDigits(n)}টি নিশ্চিত করুন" },
    cancelAll = "সব বাতিল",
    changes = { n -> "${toBnDigits(n)}টি পরিবর্তন" },
    needsOk = "আপনার অনুমতি দরকার",
    exactValues = "ঠিক যা পাঠানো হবে",
    unticked = "টিক না থাকলে বাতিল",
    showMore = "আরও দেখুন",
    showLess = "কম দেখুন",
    confirmed = "নিশ্চিত হয়েছে",
    cancelled = "বাতিল হয়েছে",
    outcomeUnknown = "ফলাফল জানা নেই",
    stepFailed = "হয়নি",
    now = "এখন",
    lines = { n -> "${toBnDigits(n)} লাইন" },
    running = "কাজ চলছে…",
    found = { n -> "${toBnDigits(n)}টি পাওয়া গেছে" },
    footer = "যেকোনো পরিবর্তনের আগে আপনার অনুমতি নেওয়া হয়। AI ভুল করতে পারে।",
    footerAllowed = "উপরে যেগুলোর অনুমতি দিয়েছেন সেগুলো ছাড়া, পরিবর্তনের আগে অনুমতি নেওয়া হয়। AI ভুল করতে পারে।",
    newMessageCancels = "নতুন মেসেজ পাঠালে অপেক্ষমাণ পরিবর্তন বাতিল হবে।",
    leaveWarning = "উত্তর এখনো লেখা হচ্ছে। তবুও চলে যাবেন?",
    tryAgain = "আবার চেষ্টা করুন",
    reload = "আবার লোড করুন",
    `continue` = "চালিয়ে যান",
    continueMessage = "চালিয়ে যাও",
    continueSmallerMessage = "তোমার আগের উত্তর বেশি লম্বা হয়ে মাঝপথে কেটে গেছে। ছোট ছোট ধাপে চালিয়ে যাও।",
    allowChoice = "নিশ্চিত করুন, এই কথোপকথনে অনুমতি দিন",
    allowHint = { tools, othersAsk ->
        "${if (tools.size > 1 || othersAsk) "শুধু " else ""}${tools.joinToString(", ") { "\"$it\"" }} এই চ্যাটে আর জিজ্ঞেস করবে না। " +
            if (othersAsk) "বাকি পরিবর্তনগুলো সবসময় জিজ্ঞেস করবে।" else "অন্য ধরনের পরিবর্তন আগের মতোই জিজ্ঞেস করবে।"
    },
    allowed = "অনুমতি আছে",
    allowedAt = { tool, time -> "জিজ্ঞেস না করে চলেছে: $time-এ আপনি \"$tool\"-এর অনুমতি দিয়েছিলেন।" },
    confirmedAllowed = "নিশ্চিত, এই চ্যাটে অনুমতি দেওয়া",
    allowanceBar = { tool -> "\"$tool\" এখানে জিজ্ঞেস না করে চলবে" },
    askEveryTime = "প্রতিবার জিজ্ঞেস করুন",
    newConversation = "নতুন কথোপকথন",
    dismiss = "ঠিক আছে",
    full = FullLabels(
        title = "এই কথোপকথন ভরে গেছে",
        text = "নতুন কথোপকথনে চালিয়ে যান: আমরা যা করছিলাম তা সাথে নিয়ে যাব। এটি আপনার ইতিহাসে থাকবে।",
        textWaiting = "উপরের পরিবর্তনটি নিশ্চিত বা বাতিল করুন, তারপর নতুন কথোপকথনে চালিয়ে যান। আমরা যা করছিলাম তা সাথে নিয়ে যাব।",
        `continue` = "নতুন কথোপকথনে চালিয়ে যান",
        startEmpty = "খালি শুরু করুন",
        placeholder = "এই কথোপকথন ভরে গেছে",
        workingTitle = "কথোপকথন সাথে নেওয়া হচ্ছে…",
        workingText = "আমরা কী করছিলাম, কী হয়েছে আর এরপর কী, তা লেখা হচ্ছে।",
        continuedFrom = { title -> "“$title” থেকে চালিয়ে যাওয়া" },
        carriedOver = "কী সাথে আনা হয়েছে",
        carriedNote = "এটি অ্যাসিস্ট্যান্টের জন্য সারাংশ, নির্দেশ নয়। পরিবর্তনে এখনো আপনার অনুমতি লাগবে; “এই কথোপকথনে অনুমতি” এখানে নতুন করে দিতে হবে।",
        carriedNoteRecord = "এটি অ্যাসিস্ট্যান্টের জন্য রেকর্ড, নির্দেশ নয়। পরিবর্তনে এখনো আপনার অনুমতি লাগবে; “এই কথোপকথনে অনুমতি” এখানে নতুন করে দিতে হবে।",
        carryOn = "কাজটি চালিয়ে যান",
        carryOnMessage = "কাজটি চালিয়ে যাও।",
        continuedIn = "নতুন কথোপকথনে চালিয়ে যাওয়া হয়েছে",
        open = "খুলুন →",
    ),
    many = ManyLabels(
        ticked = { ticked, of ->
            if (ticked == of) "${toBnDigits(of)}টিতে টিক" else "${toBnDigits(of)}টির মধ্যে ${toBnDigits(ticked)}টিতে টিক"
        },
        showAll = { n -> "সবগুলো দেখুন (${toBnDigits(n)})" },
        showFewer = "কম দেখান",
        details = "বিস্তারিত",
        counts = { c ->
            listOf(
                if (c.done != 0) "${toBnDigits(c.done)}টি হয়েছে" else "",
                if (c.failed != 0) "${toBnDigits(c.failed)}টি হয়নি" else "",
                if (c.cancelled != 0) "${toBnDigits(c.cancelled)}টি বাতিল" else "",
                if (c.unknown != 0) "${toBnDigits(c.unknown)}টির ফলাফল জানা নেই" else "",
                if (c.running != 0) "${toBnDigits(c.running)}টি চলছে" else "",
            ).filter { it.isNotEmpty() }.joinToString(" · ")
        },
        continued = "চালিয়ে যাওয়া",
        fullContinued = "ভরে গেছে · চালিয়ে যাওয়া হয়েছে",
    ),
    problems = bnPlace(DEFAULT_WORDS.getValue("bn")) + mapOf(
        ProblemCode.InProgress to ProblemLabel("এখনো উত্তর দিচ্ছে", "আগের উত্তর এখনো লেখা হচ্ছে। একটু পরে আবার চেষ্টা করুন।"),
        ProblemCode.ConversationFull to ProblemLabel(
            "এই কথোপকথন ভরে গেছে",
            "এখানে আর নতুন মেসেজ ধরবে না। উপরে কোনো পরিবর্তন অপেক্ষায় থাকলে তার উত্তর দিন, তারপর চালিয়ে যেতে নতুন কথোপকথন শুরু করুন। এটি আপনার ইতিহাসে থাকবে।",
        ),
        ProblemCode.Throttled to ProblemLabel("অনেক বেশি মেসেজ") { s ->
            if (s != null && s != 0) "আরেকটি পাঠানোর আগে ${toBnDigits(s)} সেকেন্ড অপেক্ষা করুন।" else "আরেকটি পাঠানোর আগে একটু অপেক্ষা করুন।"
        },
        ProblemCode.Paused to ProblemLabel(
            "অ্যাসিস্ট্যান্ট আপাতত বন্ধ আছে",
            "নতুন মেসেজ আপাতত পাঠানো যাচ্ছে না; পরিবর্তন নিশ্চিত বা বাতিল করলে তা হবে। পরে আবার চেষ্টা করুন; আপনার কথোপকথনগুলো এখানেই আছে।",
        ),
        ProblemCode.Unavailable to ProblemLabel("অ্যাসিস্ট্যান্ট এখন পাওয়া যাচ্ছে না", "ইন্টারনেট সংযোগ দেখে আবার চেষ্টা করুন।"),
        ProblemCode.AnswerCut to ProblemLabel("উত্তর বেশি লম্বা হয়ে গেছে", "শেষ হওয়ার আগেই থেমে গেছে। বাকিটা পেতে চালিয়ে যান।"),
        ProblemCode.StepLimit to ProblemLabel(
            "শেষ হওয়ার আগে থেমেছে",
            "একটি উত্তরে যত ধাপ নেওয়া যায় তা শেষ, কিন্তু কাজ এখনো বাকি। শেষ করতে চালিয়ে যান।",
        ),
        ProblemCode.TooLong to ProblemLabel(
            "উত্তর বেশি লম্বা হয়ে গেছে",
            "শেষ ধাপের আগেই উত্তর কেটে গেছে, তাই সেই ধাপটি করা হয়নি। ছোট ছোট ধাপে শেষ করতে চালিয়ে যান।",
        ),
        ProblemCode.CutOff to ProblemLabel("উত্তর মাঝপথে থেমে গেছে", "সংযোগ বিচ্ছিন্ন হয়েছিল। কী শেষ হয়েছে দেখতে আবার লোড করুন।"),
        ProblemCode.SelectionsRefused to ProblemLabel(
            "যা বেছেছেন তা এখানে পাঠানো যাচ্ছে না",
            "কিছুই পাঠানো হয়নি। পাঠাতে নতুন কথোপকথন শুরু করুন, বা সেটি সরিয়ে শুধু লেখা পাঠান।",
        ),
        ProblemCode.Busy to ProblemLabel("অ্যাসিস্ট্যান্ট এখন ব্যস্ত", "এই মুহূর্তে উত্তর দিতে পারেনি। একটু পরে আবার চেষ্টা করুন।"),
        ProblemCode.Refused to ProblemLabel(
            "এই কথোপকথন আর চালানো যাচ্ছে না",
            "অ্যাসিস্ট্যান্ট এখানে উত্তর দিতে পারেনি, আবার চেষ্টা করলেও হবে না। চালিয়ে যেতে নতুন কথোপকথন শুরু করুন; এটি আপনার ইতিহাসে থাকবে।",
        ),
        ProblemCode.Failed to ProblemLabel("কিছু একটা ভুল হয়েছে", "আবার চেষ্টা করুন।"),
        // Mobile only (not in the widget): the app shows its own sign-in.
        ProblemCode.SignedOut to ProblemLabel("আপনি সাইন আউট হয়ে গেছেন", "অ্যাসিস্ট্যান্ট ব্যবহার করতে আবার সাইন ইন করুন।"),
    ),
    noConversations = "এখনো কোনো কথোপকথন নেই।",
    loading = "লোড হচ্ছে…",
    modelSwitched = { "ডিজাইন মোড চালু হয়েছে" },
    modelLimit = bnLimit(DEFAULT_WORDS.getValue("bn")),
)

/** The language of a locale: Bangla for `bn…`, else English. */
internal fun langOf(locale: String?): String = if ((locale ?: "").lowercase().startsWith("bn")) "bn" else "en"

/**
 * The labels for a locale: Bangla for `bn…`, else English. [words] names the product's place and screen (only the
 * labels that say them change); [overrides] then changes any label, e.g. `{ it.copy(send = "Ask") }`.
 */
public fun labelsFor(
    locale: String?,
    words: PlaceWords = PlaceWords(),
    overrides: ((Labels) -> Labels)? = null,
): Labels {
    val lang = langOf(locale)
    val base = if (lang == "bn") BN else EN
    val defaults = DEFAULT_WORDS.getValue(lang)
    val w = Words(
        place = words.place?.of(lang)?.takeIf { it.isNotEmpty() } ?: defaults.place,
        screen = words.screen?.of(lang)?.takeIf { it.isNotEmpty() } ?: defaults.screen,
    )
    val withWords = base.copy(
        problems = base.problems + (if (lang == "bn") bnPlace(w) else enPlace(w)),
        modelLimit = if (lang == "bn") bnLimit(w) else enLimit(w),
    )
    return overrides?.invoke(withWords) ?: withWords
}
