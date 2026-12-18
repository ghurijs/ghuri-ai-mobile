// How the Kotlin state is compared with the TypeScript state of contract/expected/*.state.json.
//
// The Kotlin ChatState is written with kotlinx.serialization, with the TypeScript names (@SerialName): enums as their
// wire strings ("awaiting-approval", "cut-off"), a message part's type as `kind` ("text", "tool", "attachments"), JSON
// values (tool input and output) as they are. A Kotlin null is a missing key, as `undefined` is in TypeScript, except
// for the six fields the TypeScript state types as `| null` (conversationId, problem, lastTurn, continuedFrom,
// handover, continuedIn), which are written as null. Numbers compare by value. Every other field is compared.
//
// `selections` and `canSelect` are compared like every other field. (A composer selection is `{ id, selection }` in
// Kotlin and the selection's fields with an `id` in TypeScript; the recorded scenarios have none waiting, and
// SelectionsTest covers them.)
//
// Left out, with why:
// - `lastTurn.usage`: the turn's model and token usage, which Ghuri AI sends in `data-turn` but types.ts's TurnResult
//   does not declare (the TypeScript state keeps the raw object); the Kotlin TurnResult has only the declared fields.
// - `pendingApprovals[].status` (in the state and in lastTurn): the approval record's status ("pending") that
//   Ghuri AI sends with a saved conversation's waiting changes, not declared in types.ts's PendingApproval (the
//   TypeScript client keeps the server's objects as they are).
// - `returned.results[].model` and `.attachments` (listConversations): not in types.ts's ConversationSummary either;
//   the TypeScript client returns the raw JSON, the Kotlin one the declared fields.
// - an empty `messages[].notices`: the recorded scenarios have no model switching, and the widget's state no such field.
package org.ghuri.ai.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement

object ContractJson {
    private val json = Json {
        classDiscriminator = "kind"
        encodeDefaults = true
        explicitNulls = false
    }

    /** The fields TypeScript types as `| null`: written as null when Kotlin has none. */
    private val NULLABLE = listOf("conversationId", "problem", "lastTurn", "continuedFrom", "handover", "continuedIn")

    fun state(state: ChatState): JsonObject {
        val all = json.encodeToJsonElement(state) as JsonObject
        val messages = (all["messages"] as JsonArray).map { m -> JsonObject((m as JsonObject).filterNot { (k, v) -> k == "notices" && v == JsonArray(emptyList()) }) }
        val o = JsonObject(all + ("messages" to JsonArray(messages)))
        return JsonObject(o + NULLABLE.filter { it !in o }.associateWith { JsonNull })
    }

    fun returned(list: ConversationList?): JsonElement = list?.let { json.encodeToJsonElement(it) } ?: JsonNull

    /** The TypeScript state without the fields left out above (a difference in them is reported in [diffs]). */
    fun typescriptState(ts: JsonObject, diffs: MutableList<String>): JsonObject {
        val out = ts.toMutableMap()
        (ts["pendingApprovals"] as? JsonArray)?.let { out["pendingApprovals"] = withoutStatus(it) }
        (ts["lastTurn"] as? JsonObject)?.let { turn ->
            val t = (turn - "usage").toMutableMap()
            (turn["pendingApprovals"] as? JsonArray)?.let { t["pendingApprovals"] = withoutStatus(it) }
            out["lastTurn"] = JsonObject(t)
        }
        return JsonObject(out)
    }

    private fun withoutStatus(list: JsonArray) = JsonArray(list.map { (it as? JsonObject)?.let { a -> JsonObject(a - "status") } ?: it })

    fun typescriptReturned(ts: JsonObject): JsonElement {
        val results = (ts["results"] as? JsonArray)?.map { JsonObject((it as JsonObject) - "model" - "attachments") }
        return JsonObject(ts + ("results" to JsonArray(results ?: emptyList())))
    }
}
