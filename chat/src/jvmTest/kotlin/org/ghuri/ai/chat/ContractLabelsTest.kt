// Every label of contract/labels.json (the widget's, rendered in English and Bangla, with the default and the
// "garage"/"app" words) is checked against the Kotlin labels, with the same sample arguments. A label the widget has
// and Kotlin lacks, or the other way round, fails too.
package org.ghuri.ai.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class ContractLabelsTest {
    private fun int(a: List<JsonElement>, i: Int) = a[i].jsonPrimitive.int
    private fun str(a: List<JsonElement>, i: Int) = a[i].jsonPrimitive.content

    /** Every Kotlin label by its path in labels.json: a string, or a function of the recorded arguments. */
    private fun registry(l: Labels): Map<String, Any> {
        val m = mutableMapOf<String, Any>(
            "picture" to l.picture,
            "showPicture" to { a: List<JsonElement> -> l.showPicture(int(a, 0), int(a, 1)) },
            "attachPhoto" to l.attachPhoto,
            "removePhoto" to l.removePhoto,
            "retryPhoto" to l.retryPhoto,
            "photoProblem.type" to l.photoProblem.type,
            "photoProblem.size" to l.photoProblem.size,
            "photoProblem.count" to l.photoProblem.count,
            "photoProblem.upload" to l.photoProblem.upload,
            "photosLimit" to { a: List<JsonElement> -> l.photosLimit(int(a, 0), int(a, 1)) },
            "dropPhotos" to l.dropPhotos,
            "removeSelection" to l.removeSelection,
            "selectionsNote" to { a: List<JsonElement> -> l.selectionsNote(int(a, 0)) },
            "selectionsNeedWords" to l.selectionsNeedWords,
            "selectionsNotHere" to l.selectionsNotHere,
            "placeholder" to l.placeholder,
            "pausedPlaceholder" to l.pausedPlaceholder,
            "send" to l.send,
            "stop" to l.stop,
            "close" to l.close,
            "history" to l.history,
            "newChat" to l.newChat,
            "conversations" to l.conversations,
            "searchChats" to l.searchChats,
            "emptyTitle" to l.emptyTitle,
            "confirm" to l.confirm,
            "cancel" to l.cancel,
            "confirmN" to { a: List<JsonElement> -> l.confirmN(int(a, 0)) },
            "cancelAll" to l.cancelAll,
            "changes" to { a: List<JsonElement> -> l.changes(int(a, 0)) },
            "needsOk" to l.needsOk,
            "exactValues" to l.exactValues,
            "unticked" to l.unticked,
            "showMore" to l.showMore,
            "showLess" to l.showLess,
            "confirmed" to l.confirmed,
            "cancelled" to l.cancelled,
            "outcomeUnknown" to l.outcomeUnknown,
            "stepFailed" to l.stepFailed,
            "now" to l.now,
            "lines" to { a: List<JsonElement> -> l.lines(int(a, 0)) },
            "running" to l.running,
            "found" to { a: List<JsonElement> -> l.found(int(a, 0)) },
            "footer" to l.footer,
            "footerAllowed" to l.footerAllowed,
            "newMessageCancels" to l.newMessageCancels,
            "leaveWarning" to l.leaveWarning,
            "tryAgain" to l.tryAgain,
            "reload" to l.reload,
            "continue" to l.`continue`,
            "continueMessage" to l.continueMessage,
            "continueSmallerMessage" to l.continueSmallerMessage,
            "allowChoice" to l.allowChoice,
            "allowHint" to { a: List<JsonElement> ->
                l.allowHint(a[0].jsonArray.map { it.jsonPrimitive.content }, a[1].jsonPrimitive.boolean)
            },
            "allowed" to l.allowed,
            "allowedAt" to { a: List<JsonElement> -> l.allowedAt(str(a, 0), str(a, 1)) },
            "confirmedAllowed" to l.confirmedAllowed,
            "allowanceBar" to { a: List<JsonElement> -> l.allowanceBar(str(a, 0)) },
            "askEveryTime" to l.askEveryTime,
            "newConversation" to l.newConversation,
            "dismiss" to l.dismiss,
            "full.title" to l.full.title,
            "full.text" to l.full.text,
            "full.textWaiting" to l.full.textWaiting,
            "full.continue" to l.full.`continue`,
            "full.startEmpty" to l.full.startEmpty,
            "full.placeholder" to l.full.placeholder,
            "full.workingTitle" to l.full.workingTitle,
            "full.workingText" to l.full.workingText,
            "full.continuedFrom" to { a: List<JsonElement> -> l.full.continuedFrom(str(a, 0)) },
            "full.carriedOver" to l.full.carriedOver,
            "full.carriedNote" to l.full.carriedNote,
            "full.carriedNoteRecord" to l.full.carriedNoteRecord,
            "full.carryOn" to l.full.carryOn,
            "full.carryOnMessage" to l.full.carryOnMessage,
            "full.continuedIn" to l.full.continuedIn,
            "full.open" to l.full.open,
            "many.ticked" to { a: List<JsonElement> -> l.many.ticked(int(a, 0), int(a, 1)) },
            "many.showAll" to { a: List<JsonElement> -> l.many.showAll(int(a, 0)) },
            "many.showFewer" to l.many.showFewer,
            "many.details" to l.many.details,
            "many.counts" to { a: List<JsonElement> ->
                val c = a[0].jsonObject
                l.many.counts(
                    StepCounts(
                        done = c["done"]!!.jsonPrimitive.int,
                        failed = c["failed"]!!.jsonPrimitive.int,
                        cancelled = c["cancelled"]!!.jsonPrimitive.int,
                        unknown = c["unknown"]!!.jsonPrimitive.int,
                        running = c["running"]!!.jsonPrimitive.int,
                    ),
                )
            },
            "many.continued" to l.many.continued,
            "many.fullContinued" to l.many.fullContinued,
            "noConversations" to l.noConversations,
            "loading" to l.loading,
        )
        for ((code, label) in l.problems) {
            if (code == ProblemCode.SignedOut) continue // mobile only: not in the widget
            m["problems.${code.wire}.title"] = label.title
            m["problems.${code.wire}.text"] = { a: List<JsonElement> -> label.text(a.getOrNull(0)?.jsonPrimitive?.int) }
        }
        return m
    }

    /** Every label path of labels.json with its recorded value (a string, or the renderings of a function). */
    private fun flatten(prefix: String, o: JsonObject, out: MutableMap<String, JsonElement>) {
        for ((k, v) in o) {
            val path = if (prefix.isEmpty()) k else "$prefix.$k"
            if (v is JsonObject) flatten(path, v, out) else out[path] = v
        }
    }

    private fun words(w: JsonObject): PlaceWords {
        fun word(key: String) = (w[key] as? JsonObject)?.let {
            LocalWord(en = it["en"]?.jsonPrimitive?.content, bn = it["bn"]?.jsonPrimitive?.content)
        }
        return PlaceWords(place = word("place"), screen = word("screen"))
    }

    @Test
    fun `every label matches the widget's, in every variant`() {
        val file = parse(fixture("labels.json")).jsonObject
        assertEquals(setOf("en", "bn", "en-garage", "bn-garage"), file.keys)
        var checked = 0
        val failures = mutableListOf<String>()
        for ((variant, v) in file) {
            val o = v.jsonObject
            val labels = labelsFor(o["locale"]!!.jsonPrimitive.content, words(o["words"]!!.jsonObject))
            val recorded = mutableMapOf<String, JsonElement>()
            flatten("", o["labels"]!!.jsonObject, recorded)
            val kotlin = registry(labels)
            for (missing in recorded.keys - kotlin.keys) failures.add("$variant: $missing is in labels.json, not in Kotlin")
            for (extra in kotlin.keys - recorded.keys) failures.add("$variant: $extra is in Kotlin, not in labels.json")
            for ((path, value) in recorded) {
                val label = kotlin[path] ?: continue
                if (value is JsonPrimitive) {
                    checked++
                    if (label != value.content) failures.add("$variant: $path: \"$label\" != \"${value.content}\"")
                } else {
                    @Suppress("UNCHECKED_CAST")
                    val render = label as? (List<JsonElement>) -> String
                    if (render == null) {
                        failures.add("$variant: $path is a function in the widget, a string in Kotlin")
                        continue
                    }
                    for (r in (value as JsonArray)) {
                        checked++
                        val args = r.jsonObject["args"]!!.jsonArray
                        val text = r.jsonObject["text"]!!.jsonPrimitive.content
                        val got = render(args)
                        if (got != text) failures.add("$variant: $path$args: \"$got\" != \"$text\"")
                    }
                }
            }
        }
        if (failures.isNotEmpty()) fail("${failures.size} labels differ:\n" + failures.joinToString("\n"))
        println("labels: $checked renderings checked in ${file.size} variants")
        assertTrue(checked > 400)
    }

    @Test
    fun `a word ending in a vowel, one language given, and whole-label overrides`() {
        assertEquals(
            "এই গাড়িতে এটি করার অনুমতি আপনার নেই।",
            labelsFor("bn", PlaceWords(place = LocalWord(bn = "গাড়ি"))).problem(ProblemCode.Forbidden).text(null),
        )
        assertEquals(
            "স্টোরে পৌঁছানো যায়নি",
            labelsFor("bn", PlaceWords(place = LocalWord(en = "garage"))).problem(ProblemCode.StoreUnreachable).title,
        )
        val own = labelsFor("en", PlaceWords(LocalWord("garage", "গ্যারেজ"))) {
            it.copy(problems = it.problems + (ProblemCode.Forbidden to ProblemLabel("No", "Ask the owner.")), send = "Ask")
        }
        assertEquals("Ask the owner.", own.problem(ProblemCode.Forbidden).text(null))
        assertEquals("Ask", own.send)
        assertEquals("Couldn't reach your garage", own.problem(ProblemCode.StoreUnreachable).title)
        assertEquals("bn", langOf("bn-BD"))
        assertEquals("en", langOf(null))
    }

    @Test
    fun `the signed-out problem has words in both languages`() {
        for (locale in listOf("en", "bn")) {
            val p = labelsFor(locale).problem(ProblemCode.SignedOut)
            assertTrue(p.title.isNotBlank() && p.text(null).isNotBlank())
        }
        // Every problem code has a label.
        for (code in ProblemCode.entries) {
            labelsFor("en").problem(code)
            labelsFor("bn").problem(code)
        }
    }
}
