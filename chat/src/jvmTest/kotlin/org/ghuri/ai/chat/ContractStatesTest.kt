// Every scenario of contract/expected/*.state.json, replayed from its recorded steps on the recorded fixtures, must
// end in the state the TypeScript ChatClient ends in, field for field. How the Kotlin state is written as that JSON
// (and the few fields left out, with why) is in ContractJson below.
package org.ghuri.ai.chat

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class ContractStatesTest {
    private val scenarios: List<File> =
        File(CONTRACT, "expected").listFiles { f -> f.name.endsWith(".state.json") }!!.sortedBy { it.name }

    /** The first [n] events of a recorded stream, as a connection that dropped after them delivers it. */
    private fun cutStream(text: String, n: Int): String = text.split("\n\n")
        .filter { it.startsWith("data: ") }
        .take(n)
        .joinToString("") { "$it\n\n" }

    private fun reply(a: JsonObject): Reply {
        val (file, key) = a["fixture"]!!.jsonPrimitive.content.split('#').let { it[0] to it.getOrNull(1) }
        if (file.endsWith(".sse")) {
            val cutAfter = a["cutAfter"]?.jsonPrimitive?.intOrNull
            return sseReply(if (cutAfter == null) fixture(file) else cutStream(fixture(file), cutAfter))
        }
        val body = parse(fixture(file)).jsonObject
        if (file == "answers.json") {
            val answer = body[key]!!.jsonObject
            val headers = (answer["headers"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap()
            return jsonReply(answer["body"].toString(), answer["status"]!!.jsonPrimitive.intOrNull!!, headers)
        }
        val status = a["status"]?.jsonPrimitive?.intOrNull ?: 200
        return jsonReply((if (key != null) body[key]!! else body).toString(), status)
    }

    private class Run(val state: ChatState, val returned: ConversationList?, val requests: List<String>)

    private fun run(steps: JsonArray): Run = runBlocking {
        val api = FakeApi()
        for (step in steps) for (a in step.jsonObject["answers"]!!.jsonArray) {
            val o = a.jsonObject
            api.on(o["method"]!!.jsonPrimitive.content, o["path"]!!.jsonPrimitive.content, reply(o))
        }
        val chat = makeChat(api)
        var returned: ConversationList? = null
        for (s in steps) {
            val step = s.jsonObject
            when (val action = step["action"]!!.jsonPrimitive.content) {
                "send" -> chat.send(step["text"]!!.jsonPrimitive.content)
                "approveAll" -> chat.approveAll()
                "decide" -> chat.decide(
                    chat.state.value.pendingApprovals.map {
                        Decision(
                            it.approvalId,
                            approved = true,
                            allowForConversation = step["allowForConversation"]!!.jsonPrimitive.booleanOrNull,
                        )
                    },
                )
                "openConversation" -> chat.openConversation(step["id"]!!.jsonPrimitive.content)
                "listConversations" -> returned = chat.listConversations(limit = step["limit"]!!.jsonPrimitive.intOrNull!!)
                "continueConversation" -> chat.continueConversation()
                "loadCapabilities" -> chat.loadCapabilities()
                else -> fail("A step the port does not know: $action")
            }
        }
        val state = chat.state.value
        chat.close()
        Run(state, returned, api.requests.map { "${it.method} ${it.path}" })
    }

    @Test
    fun `every scenario of the contract is here`() {
        // 35 at ghuri-ai 398fe4f; a new one upstream shows up as a new file and runs below.
        assertTrue(scenarios.size >= 35, "expected at least 35 scenarios, found ${scenarios.size}")
    }

    @Test
    fun `every scenario ends in the TypeScript state`() {
        val failures = mutableListOf<String>()
        for (file in scenarios) {
            val name = file.name.removeSuffix(".state.json")
            val expected = parse(file.readText()).jsonObject
            val steps = expected["steps"]!!.jsonArray
            val result = try {
                run(steps)
            } catch (e: Throwable) {
                failures.add("$name: ${e::class.simpleName}: ${e.message}")
                continue
            }
            // Every answer was asked for, in order: a scenario that stops early would record the wrong state.
            val asked = steps.flatMap { s ->
                s.jsonObject["answers"]!!.jsonArray.map { "${it.jsonObject["method"]!!.jsonPrimitive.content} ${it.jsonObject["path"]!!.jsonPrimitive.content}" }
            }
            if (result.requests != asked) failures.add("$name: requests ${result.requests} != $asked")

            val diffs = mutableListOf<String>()
            val tsState = ContractJson.typescriptState(expected["state"]!!.jsonObject, diffs)
            diff("state", tsState, ContractJson.state(result.state), diffs)
            expected["returned"]?.let { r ->
                diff("returned", ContractJson.typescriptReturned(r.jsonObject), ContractJson.returned(result.returned), diffs)
            }
            if (diffs.isNotEmpty()) failures.add("$name:\n  " + diffs.joinToString("\n  "))
            else println("contract: $name matches")
        }
        if (failures.isNotEmpty()) fail("${failures.size} of ${scenarios.size} scenarios differ:\n" + failures.joinToString("\n"))
        println("contract: all ${scenarios.size} scenarios match the TypeScript state")
    }

    @Test
    fun `the comparison itself finds a difference`() {
        val diffs = mutableListOf<String>()
        diff("x", parse("""{"a":[1,{"b":"c"}],"n":1.0}"""), parse("""{"a":[1,{"b":"d"}],"n":1}"""), diffs)
        assertEquals(listOf("x.a[1].b: \"c\" != \"d\""), diffs)
    }
}

/** Walks two JSON values and lists every path where they differ. Numbers compare by value (1 and 1.0 are equal). */
fun diff(path: String, ts: JsonElement?, kt: JsonElement?, out: MutableList<String>) {
    when {
        ts is JsonObject && kt is JsonObject -> {
            for (k in (ts.keys + kt.keys).sorted()) {
                when {
                    k !in kt -> out.add("$path.$k: only in TypeScript (${ts[k]})")
                    k !in ts -> out.add("$path.$k: only in Kotlin (${kt[k]})")
                    else -> diff("$path.$k", ts[k], kt[k], out)
                }
            }
        }
        ts is JsonArray && kt is JsonArray -> {
            if (ts.size != kt.size) out.add("$path: ${ts.size} items in TypeScript, ${kt.size} in Kotlin")
            for (i in 0 until minOf(ts.size, kt.size)) diff("$path[$i]", ts[i], kt[i], out)
        }
        ts is JsonPrimitive && kt is JsonPrimitive && ts !is JsonNull && kt !is JsonNull && !ts.isString && !kt.isString &&
            ts.content.toDoubleOrNull() != null && ts.content.toDoubleOrNull() == kt.content.toDoubleOrNull() -> Unit
        ts != kt -> out.add("$path: $ts != $kt")
    }
}
