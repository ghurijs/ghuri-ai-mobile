// A saved conversation (`GET /v1/conversations/<id>`) as the client's messages, ported from the widget's
// core/history.ts. Ghuri AI stores AI SDK model messages: `user`, then `assistant` and `tool` messages until the next
// user message. Everything between two user messages becomes one assistant message, as it was shown while it streamed.
package org.ghuri.ai.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement

private val historyJson = Json { ignoreUnknownKeys = true }

private fun JsonElement?.obj(): JsonObject? = this as? JsonObject

private fun ghuriOf(p: JsonObject): JsonObject? = p["providerOptions"].obj()?.get("ghuri").obj()

/** The photos a saved user message carries (Ghuri AI keeps them under `providerOptions.ghuri.attachments`). */
private fun photosOf(p: JsonObject): List<Attachment>? {
    val list = ghuriOf(p)?.get("attachments") as? JsonArray ?: return null
    return list.mapNotNull { a ->
        val o = a.obj() ?: return@mapNotNull null
        if (o["ref"].str() == null || o["name"].str() == null) return@mapNotNull null
        try {
            historyJson.decodeFromJsonElement<Attachment>(o)
        } catch (_: Exception) {
            null
        }
    }
}

/** What a saved user message pointed at (Ghuri AI keeps it under `providerOptions.ghuri.selections`). */
private fun selectionsOf(p: JsonObject): List<PageSelection>? {
    val list = ghuriOf(p)?.get("selections") as? JsonArray ?: return null
    return list.mapNotNull { s ->
        val o = s.obj() ?: return@mapNotNull null
        val label = o["label"].str() ?: return@mapNotNull null
        try {
            historyJson.decodeFromJsonElement<PageSelection>(o)
        } catch (_: Exception) {
            // A field in a shape this version does not read: the chip still shows what it was.
            PageSelection(label = label)
        }
    }
}

/** A note Ghuri AI added to the message for the model (today's date): not the user's words, never shown. */
private fun isNote(p: JsonElement): Boolean = (p.obj()?.let { ghuriOf(it) }?.get("note")).str() != null

private fun textOf(content: JsonElement?): String {
    content.str()?.let { return it }
    val parts = content as? JsonArray ?: return ""
    return parts.mapNotNull { it.obj() }
        .filter {
            it["type"].str() == "text" && it["text"].str() != null && photosOf(it) == null && selectionsOf(it) == null &&
                !isNote(it)
        }
        .joinToString("") { it["text"].str()!! }
}

/** What `Object.assign(part, outputOf(output))` sets on a step: only the fields named here are written. */
private fun applyOutput(part: MTool, output: JsonElement?) {
    val o = output.obj()
    val type = o?.get("type")
    when (if (type == null) null else type.str() ?: "\u0000other") {
        "execution-denied" -> {
            part.state = ToolState.Denied
            part.errorText = o!!["reason"].str()
        }
        "error-text", "error-json" -> {
            part.state = ToolState.Error
            val v = o!!["value"]
            part.errorText = v.str() ?: jsonStringify(v)
        }
        null -> {
            // No type: the saved output as it is.
            part.state = ToolState.Done
            part.output = output
        }
        "content" -> {
            // A result with pictures: its text, and the pictures for the step's thumbnails.
            val split = splitSavedOutput(output)
            part.state = ToolState.Done
            part.output = split.output
            if (split.images.isNotEmpty()) part.images = split.images
        }
        else -> {
            // Saved results keep the server's text; JSON text is parsed for cards and counts.
            part.state = ToolState.Done
            part.output = parsedOutput(o!!["value"])
        }
    }
}

/** `String(value ?? '')`: a string as it is, a missing or null value as "", anything else as its JSON. */
internal fun jsString(v: JsonElement?): String = when {
    v == null || v is kotlinx.serialization.json.JsonNull -> ""
    v is JsonPrimitive -> v.content
    else -> v.toString()
}

/** `JSON.stringify` of a value (undefined stays undefined). */
internal fun jsonStringify(v: JsonElement?): String? = v?.toString()

/**
 * Convert saved messages. [titles] (tool name → title) labels tool steps; saved messages do not carry titles, so it
 * holds what the client learnt while streaming, plus the titles of [pending] approvals (added to it here).
 */
internal fun messagesFromHistory(
    messages: List<JsonElement>,
    pending: List<PendingApproval> = emptyList(),
    titles: MutableMap<String, String> = mutableMapOf(),
): MutableList<MMessage> {
    val out = mutableListOf<MMessage>()
    val tools = LinkedHashMap<String, MTool>()
    val byApproval = mutableMapOf<String, MTool>()
    for (a in pending) a.title?.takeIf { it.isNotEmpty() }?.let { titles[a.toolName] = it }
    var assistant: MMessage? = null
    var n = 0

    fun current(): MMessage {
        assistant?.let { return it }
        val m = MMessage("h${n++}", Role.Assistant)
        out.add(m)
        assistant = m
        return m
    }

    for (raw in messages) {
        val m = raw.obj() ?: continue
        val role = m["role"].str()
        val content = m["content"]
        if (role == "user") {
            assistant = null
            val list = (content as? JsonArray)?.mapNotNull { it.obj() }
            // The photo list the model read is not shown as text; its photos are.
            val photos = list?.flatMap { photosOf(it) ?: emptyList() } ?: emptyList()
            val text = textOf(content)
            // Only Ghuri AI's notes (a continued conversation's first message is its hand-over): nothing the user wrote.
            if (text.isEmpty() && photos.isEmpty() && content is JsonArray && content.isNotEmpty() &&
                content.all(::isNote)
            ) {
                continue
            }
            val picked = list?.flatMap { selectionsOf(it) ?: emptyList() } ?: emptyList()
            val parts = mutableListOf<MPart>()
            if (picked.isNotEmpty()) parts.add(MSelections("h${n++}", picked))
            if (photos.isNotEmpty()) parts.add(MAttachments("h${n++}", photos))
            if (text.isNotEmpty() || photos.isEmpty()) parts.add(MText("h${n++}", text))
            out.add(MMessage("h${n++}", Role.User, parts))
            continue
        }
        if (role == "assistant") {
            val msg = current()
            val items: List<JsonElement> = when (content) {
                is JsonPrimitive -> if (content.isString) {
                    listOf(JsonObject(mapOf("type" to JsonPrimitive("text"), "text" to content)))
                } else {
                    emptyList()
                }
                is JsonArray -> content
                else -> emptyList()
            }
            for (pe in items) {
                val p = pe.obj() ?: continue
                val type = p["type"].str()
                val text = p["text"].str()
                val toolCallId = p["toolCallId"].str()
                if (type == "text" && !text.isNullOrEmpty()) {
                    val last = msg.parts.lastOrNull()
                    if (last is MText) last.text += text else msg.parts.add(MText("h${n++}", text))
                } else if (type == "tool-call" && toolCallId != null) {
                    val toolName = jsString(p["toolName"])
                    val part = MTool(toolCallId, toolName, ToolState.Running)
                    titles[toolName]?.takeIf { it.isNotEmpty() }?.let { part.title = it }
                    part.input = p["input"]
                    tools[toolCallId] = part
                    msg.parts.add(part)
                } else if (type == "tool-approval-request" && toolCallId != null) {
                    val part = tools[toolCallId]
                    if (part != null) {
                        val approvalId = p["approvalId"].str()
                        part.state = ToolState.AwaitingApproval
                        part.approvalId = approvalId
                        if (approvalId != null) byApproval[approvalId] = part
                    }
                }
            }
            continue
        }
        if (role == "tool" && content is JsonArray) {
            for (pe in content) {
                val p = pe.obj() ?: continue
                when (p["type"].str()) {
                    "tool-approval-response" -> {
                        val part = p["approvalId"].str()?.let { byApproval[it] }
                        if (part != null && part.state == ToolState.AwaitingApproval) {
                            val approved = (p["approved"] as? JsonPrimitive)?.booleanOrNull == true
                            part.state = if (approved) ToolState.Running else ToolState.Denied
                        }
                    }
                    "tool-result" -> {
                        val part = p["toolCallId"].str()?.let { tools[it] }
                        if (part != null) applyOutput(part, p["output"])
                    }
                }
            }
        }
    }

    // A call still waiting is only waiting if the server says so (anything else was closed by a later message).
    val waiting = pending.map { it.toolCallId }.toSet()
    for (part in tools.values) {
        if (part.state == ToolState.AwaitingApproval && part.toolCallId !in waiting) part.state = ToolState.Denied
    }
    return out.filter { it.parts.isNotEmpty() }.toMutableList()
}
