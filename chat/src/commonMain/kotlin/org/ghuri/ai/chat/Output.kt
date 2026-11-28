// Tool results for display, ported from the widget's core/output.ts. Many MCP servers send their JSON only as text;
// cards, events and counts want the object.
package org.ghuri.ai.chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** A picture a tool returned (a screenshot of a draft design, for example), base64. */
@Serializable
public data class ToolImage(
    val mediaType: String,
    val data: String,
    val width: Int? = null,
    val height: Int? = null,
)

private val outputJson = Json { ignoreUnknownKeys = true }

internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Text that is a JSON object or array, parsed; anything else unchanged. */
public fun parsedOutput(output: JsonElement?): JsonElement? {
    val s = output.str() ?: return output
    val t = s.trim()
    if (!(t.startsWith("{") && t.endsWith("}")) && !(t.startsWith("[") && t.endsWith("]"))) return output
    return try {
        val value = outputJson.parseToJsonElement(t)
        if (value is JsonObject || value is JsonArray) value else output
    } catch (_: Exception) {
        output
    }
}

private val IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/webp")
private val BASE64 = Regex("^[A-Za-z0-9+/=]+$")

/** A finite number as an Int, like `Number.isFinite` keeps it (a fraction is dropped here: pixels are whole). */
private fun finiteInt(e: JsonElement?): Int? {
    val p = e as? JsonPrimitive ?: return null
    if (p.isString) return null
    p.intOrNull?.let { return it }
    val d = p.doubleOrNull ?: return null
    return if (d.isFinite()) d.toInt() else null
}

private fun cleanImage(i: JsonElement?): ToolImage? {
    val o = i as? JsonObject ?: return null
    val data = o["data"].str() ?: return null
    val mediaType = o["mediaType"].str() ?: return null
    if (mediaType !in IMAGE_TYPES) return null
    // base64 only: never a URL or markup.
    if (!BASE64.matches(data)) return null
    return ToolImage(mediaType, data, finiteInt(o["width"]), finiteInt(o["height"]))
}

/** A tool result split into what cards show and the pictures it carries. */
public data class SplitOutput(val output: JsonElement?, val images: List<ToolImage>)

/**
 * A live tool result (`tool-output-available`): Ghuri AI streams checked pictures as
 * `{ ghuriToolImages: 1, output, images }`; only this shape draws pictures here.
 */
public fun splitToolOutput(raw: JsonElement?): SplitOutput {
    val r = raw as? JsonObject
    val marker = r?.get("ghuriToolImages") as? JsonPrimitive
    val images = r?.get("images")
    if (r != null && marker != null && !marker.isString && marker.doubleOrNull == 1.0 && images is JsonArray) {
        return SplitOutput(parsedOutput(r["output"]), images.mapNotNull(::cleanImage))
    }
    return SplitOutput(parsedOutput(raw), emptyList())
}

/**
 * A saved tool result with pictures: what the model was given (`{ type: 'content', value: [text…, file…] }`).
 */
public fun splitSavedOutput(saved: JsonElement?): SplitOutput {
    val value = ((saved as? JsonObject)?.get("value") as? JsonArray) ?: JsonArray(emptyList())
    val text = value
        .filter { (it as? JsonObject)?.get("type").str() == "text" && (it as JsonObject)["text"].str() != null }
        .joinToString("\n") { (it as JsonObject)["text"].str()!! }
    val images = value
        .filter {
            val p = it as? JsonObject
            p?.get("type").str() == "file" && ((p?.get("data") as? JsonObject)?.get("type")).str() == "data"
        }
        .mapNotNull {
            val p = it as JsonObject
            cleanImage(
                JsonObject(
                    buildMap {
                        p["mediaType"]?.let { m -> put("mediaType", m) }
                        (p["data"] as JsonObject)["data"]?.let { d -> put("data", d) }
                    },
                ),
            )
        }
    return SplitOutput(parsedOutput(JsonPrimitive(text)), images)
}
