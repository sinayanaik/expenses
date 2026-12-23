package io.github.sinayanaik.expenses.sync

import io.github.sinayanaik.expenses.core.Connection
import io.github.sinayanaik.expenses.data.objects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class Answer(val status: Int, val body: String)

/** The network, so that tests can stand in for it. Throws IOException when there is no answer. */
fun interface Http { suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): Answer }

object RealHttp : Http {
    override suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): Answer = runInterruptible(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false                    // your key and entries go to your project and nowhere else
            c.useCaches = false
            headers.forEach(c::setRequestProperty)
            if (body != null) {
                c.doOutput = true                                // not streamed: then Java loses the reason when the answer is 401
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = c.responseCode
            Answer(status, (if (status < 400) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty())
        } finally {
            c.disconnect()
        }
    }
}

/**
 * The server said no. [code] is the database's own code when one row was the problem, null when it was anything else.
 * [oldTables]: its tables miss a column that this version of the app has. [noTable]: or a whole table.
 */
class ServerError(val status: Int, val code: String?, message: String, val oldTables: Boolean = false, val noTable: Boolean = false) : Exception(message)

data class Session(val userId: String, val email: String, val accessToken: String, val refreshToken: String, val expiresAt: Long)

/** The few calls that js/supabase.js and js/sync.js make through supabase-js. */
class Supabase(private val connection: Connection, private val http: Http, private val now: () -> Long = System::currentTimeMillis) {

    private suspend fun call(method: String, path: String, token: String? = null, body: Any? = null, prefer: String? = null): String {
        val answer = http.send(method, connection.url + path, buildMap {
            put("apikey", connection.key)
            put("Accept", "application/json")
            if (token != null) put("Authorization", "Bearer $token")
            if (body != null) put("Content-Type", "application/json")
            if (prefer != null) put("Prefer", prefer)
        }, body?.toString())
        if (answer.status in 200..299) return answer.body
        val said = try { JSONObject(answer.body) } catch (_: JSONException) { JSONObject() }
        val why = listOf("message", "msg", "error_description", "error").firstNotNullOfOrNull { k -> said.optString(k).takeIf { it.isNotEmpty() && it != "null" } }
        // The database names every problem with five characters. PGRST… is about the request, not a row.
        val code = said.optString("code").takeIf { path.startsWith("/rest/") }
        throw ServerError(answer.status, code?.takeIf { it.length == 5 }, why ?: "The project answered ${answer.status}", oldTables = code in NO_SUCH_COLUMN, noTable = code in NO_SUCH_TABLE)
    }

    /** Whether the project knows this address and key. */
    suspend fun test() {
        try {
            call("GET", "/auth/v1/settings")
        } catch (e: ServerError) {
            throw ServerError(e.status, null, if (e.status == 401 || e.status == 403) "The project rejected this key" else "The project answered ${e.status}: check the URL")
        }
    }

    // ---- Signing in with a code from an email ------------------------------------------------

    suspend fun sendCode(email: String) { call("POST", "/auth/v1/otp", body = JSONObject().put("email", email).put("create_user", true)) }

    suspend fun verify(email: String, code: String): Session =
        session(call("POST", "/auth/v1/verify", body = JSONObject().put("type", "email").put("email", email).put("token", code)))

    suspend fun refresh(old: Session): Session =
        session(call("POST", "/auth/v1/token?grant_type=refresh_token", body = JSONObject().put("refresh_token", old.refreshToken)))

    /** Only this phone: the web app stays signed in. */
    suspend fun signOut(session: Session) { call("POST", "/auth/v1/logout?scope=local", session.accessToken) }

    private fun session(body: String): Session = JSONObject(body).run {
        val user = getJSONObject("user")
        Session(user.getString("id"), user.optString("email"), getString("access_token"), getString("refresh_token"), now() + getLong("expires_in") * 1000)
    }

    // ---- Rows ----------------------------------------------------------------------------------

    /** With [onlyNew], a row the server has already stays as it is there. */
    suspend fun upsert(session: Session, table: String, rows: List<JSONObject>, onlyNew: Boolean) {
        call("POST", "/rest/v1/$table?on_conflict=id", session.accessToken, JSONArray(rows),
            prefer = "resolution=${if (onlyNew) "ignore" else "merge"}-duplicates,return=minimal,missing=default")
    }

    /** The next rows changed after [since], oldest change first. */
    suspend fun changed(session: Session, table: String, since: String): List<JSONObject> =
        JSONArray(call("GET", "/rest/v1/$table?select=*&updated_at=gt.${URLEncoder.encode(since, "UTF-8")}&order=updated_at&limit=$PAGE", session.accessToken)).objects()

    private companion object {
        const val PAGE = 1000
        val NO_SUCH_COLUMN = setOf("PGRST204", "42703")          // from the API, and from the database itself
        val NO_SUCH_TABLE = setOf("PGRST205", "42P01")
    }
}
