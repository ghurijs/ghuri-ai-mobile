// GoGarageBD's API, as much as the demo needs: sign in by SMS code, and the Ghuri AI session endpoints
// (api/src/assistant/views.ts in gogarage-bd), which take the person's JWT and the garage in X-Garage-Id.
//
// The JWT and the refresh token live in this object's memory only: never written to disk, never logged. Closing the
// app signs the demo out.
package org.ghuri.ai.demo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.ghuri.ai.chat.SessionInfo
import org.ghuri.ai.chat.SessionProvider
import org.ghuri.ai.chat.SignedOutException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** A refused or failed request. [detail] is the server's own sentence when it sent one. */
class GoGarageException(val status: Int, val code: String?, val detail: String?) :
    Exception(detail ?: code ?: "HTTP $status")

@Serializable
data class Membership(val garageId: Long, val garageName: String, val role: String)

@Serializable
data class Me(val id: Long, val name: String = "", val phone: String? = null, val memberships: List<Membership> = emptyList())

@Serializable
private data class SignedIn(val access: String, val refresh: String, val user: Me) {
    override fun toString() = "SignedIn(user=${user.id})"
}

@Serializable
private data class Refreshed(val access: String, val refresh: String? = null) {
    override fun toString() = "Refreshed(…)"
}

@Serializable
private data class CodeSent(val sent: Boolean)

class GoGarage(private val baseUrl: String = "https://api.gogarage.app") {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val tokenLock = Mutex()

    @Volatile private var access: String? = null
    @Volatile private var refresh: String? = null

    /** `en` or `bn`: the server's own messages come back in it. */
    @Volatile var language: String = "en"

    val signedIn: Boolean get() = access != null

    /** Sends the SMS code to [phone] (any way it is written; without a country code it is read as Bangladesh). */
    suspend fun requestCode(phone: String) {
        val body = buildJsonObject { put("phone", phone.trim()) }
        json.decodeFromString<CodeSent>(call("POST", "api/auth/otp/request/", body.toString(), auth = false).second)
    }

    /** Signs in with the code; returns who signed in and their garages. */
    suspend fun verify(phone: String, code: String): Me {
        val body = buildJsonObject {
            put("phone", phone.trim())
            put("code", code.trim())
        }
        val signedIn = json.decodeFromString<SignedIn>(call("POST", "api/auth/otp/verify/", body.toString(), auth = false).second)
        access = signedIn.access
        refresh = signedIn.refresh
        return signedIn.user
    }

    /** Revokes the refresh token on the server (which also ends the person's assistant sessions), and forgets both. */
    suspend fun signOut() {
        val r = refresh
        access = null
        refresh = null
        if (r != null) {
            runCatching { call("POST", "api/auth/signout/", buildJsonObject { put("refresh", r) }.toString(), auth = false) }
        }
    }

    /** The Ghuri AI sessions of the signed-in person in [garageId]. */
    fun sessions(garageId: Long): SessionProvider = object : SessionProvider {
        override suspend fun start(): SessionInfo =
            json.decodeFromString(asMember(garageId, "POST", "api/assistant/sessions/", "{}"))

        override suspend fun refreshUserToken(sessionId: String) {
            asMember(garageId, "POST", "api/assistant/sessions/${segment(sessionId)}/refresh/", "{}")
        }

        override suspend fun end(sessionId: String) {
            asMember(garageId, "DELETE", "api/assistant/sessions/${segment(sessionId)}/", null)
        }
    }

    private fun segment(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** A call as the signed-in person; a refused token is refreshed once. Signed out → [SignedOutException]. */
    private suspend fun asMember(garageId: Long, method: String, path: String, body: String?): String {
        val stale = access ?: throw SignedOutException()
        val (status, text) = call(method, path, body, auth = true, garage = garageId, okStatuses = setOf(401))
        if (status != 401) return text
        renew(stale)
        val (again, text2) = call(method, path, body, auth = true, garage = garageId, okStatuses = setOf(401))
        if (again == 401) throw SignedOutException()
        return text2
    }

    private suspend fun renew(stale: String) = tokenLock.withLock {
        if (access != null && access != stale) return@withLock
        val r = refresh ?: throw SignedOutException()
        try {
            val refreshed = json.decodeFromString<Refreshed>(
                call("POST", "api/auth/token/refresh/", buildJsonObject { put("refresh", r) }.toString(), auth = false).second,
            )
            access = refreshed.access
            refreshed.refresh?.let { refresh = it }
        } catch (e: GoGarageException) {
            if (e.status == 401 || e.status == 400) {
                access = null
                refresh = null
                throw SignedOutException()
            }
            throw e
        }
    }

    /** One request. Returns the status and body; a status that is not 2xx (or in [okStatuses]) throws. */
    private suspend fun call(
        method: String,
        path: String,
        body: String?,
        auth: Boolean,
        garage: Long? = null,
        okStatuses: Set<Int> = emptySet(),
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val url = URL(baseUrl.trimEnd('/') + "/" + path)
        require(url.protocol == "https") { "https only" }
        val c = url.openConnection() as HttpsURLConnection
        try {
            c.requestMethod = method
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("Accept-Language", language)
            if (auth) access?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            garage?.let { c.setRequestProperty("X-Garage-Id", it.toString()) }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = c.responseCode
            val text = (if (status in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } ?: ""
            if (status in 200..299 || status in okStatuses) return@withContext status to text
            throw failure(status, text)
        } catch (e: GoGarageException) {
            throw e
        } catch (e: SignedOutException) {
            throw e
        } catch (e: Exception) {
            throw GoGarageException(0, "offline", null)
        } finally {
            c.disconnect()
        }
    }

    /** `{ detail, code }`, or a field error `{ phone: ["…"] }`. */
    private fun failure(status: Int, text: String): GoGarageException {
        val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        val detail = (obj?.get("detail") as? JsonPrimitive)?.content
            ?: obj?.values?.firstNotNullOfOrNull { ((it as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.content }
        val code = (obj?.get("code") as? JsonPrimitive)?.content
        return GoGarageException(status, code, detail)
    }
}
