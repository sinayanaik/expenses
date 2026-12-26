package io.github.sinayanaik.expenses.sync

import io.github.sinayanaik.expenses.core.Connection
import io.github.sinayanaik.expenses.data.Later
import io.github.sinayanaik.expenses.data.Replica
import io.github.sinayanaik.expenses.data.Row
import io.github.sinayanaik.expenses.data.ServerCopy
import io.github.sinayanaik.expenses.data.TABLES
import io.github.sinayanaik.expenses.data.Table
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.IOException
import java.time.Instant

sealed interface SyncStatus {
    /** Nothing tried since the app started. */
    data object Idle : SyncStatus
    data object Running : SyncStatus
    data object Done : SyncStatus
    /** No connection, or the project cannot be reached. */
    data object Offline : SyncStatus
    data class Failed(val why: String) : SyncStatus
}

/** [email] is null when not signed in. */
data class SyncState(val connection: Connection?, val email: String?, val status: SyncStatus)

class SignedOut : Exception("You were signed out. Sign in again to go on syncing")

/** Sends what changed here, then fetches what changed elsewhere. A port of js/sync.js. */
class Syncer(private val account: Account, private val replica: Replica, private val http: Http = RealHttp, private val now: () -> Instant = Instant::now) {
    private val one = Mutex()                                    // one at a time: a refresh token works only once
    private val waits = linkedSetOf<String>()                    // what the project has no place for yet
    private val _state = MutableStateFlow(SyncState(account.connection, account.session?.email, SyncStatus.Idle))
    val state: StateFlow<SyncState> = _state
    val signedIn get() = account.session != null

    private fun show(status: SyncStatus) = _state.update { SyncState(account.connection, account.session?.email, status) }
    private fun server() = Supabase(checkNotNull(account.connection) { "No connection" }, http) { now().toEpochMilli() }

    // ---- Connection and account --------------------------------------------------------------

    /** Throws when the project says that the address or key is wrong, or IOException when it cannot be asked. */
    suspend fun test(c: Connection) = Supabase(c, http).test()

    /** Entries of an account go to that account only, so its project cannot be changed for another one. */
    suspend fun connect(c: Connection) = one.withLock { check(account.session == null); account.connection = c; show(SyncStatus.Idle) }

    suspend fun sendCode(email: String) = server().sendCode(email)

    suspend fun signIn(email: String, code: String) = one.withLock {
        val session = server().verify(email, code)
        val owner = replica.user()
        check(owner == null || owner == session.userId) { "This phone has the entries of another account. Sign in with that one, or remove the connection first" }
        account.session = session
        show(SyncStatus.Idle)
    }

    /** Clears this phone. What was synced stays in the account. With [disconnect] the address and key go too. */
    suspend fun signOut(disconnect: Boolean) = one.withLock {
        account.session?.let { s -> try { server().signOut(s) } catch (_: IOException) { } catch (_: ServerError) { } }
        if (replica.user() != null) replica.forget()
        account.session = null
        if (disconnect) account.connection = null
        show(SyncStatus.Idle)
    }

    // ---- Syncing -------------------------------------------------------------------------------

    suspend fun sync(): SyncStatus = one.withLock {
        if (!signedIn) return@withLock _state.value.status
        show(SyncStatus.Running)
        val result = try {
            everything()
        } catch (e: CancellationException) {
            show(SyncStatus.Idle)
            throw e
        } catch (_: IOException) {
            SyncStatus.Offline
        } catch (e: Exception) {
            SyncStatus.Failed(e.message ?: e.toString())
        }
        show(result)
        result
    }

    private suspend fun everything(): SyncStatus {
        val user = account.session!!.userId
        if (replica.user() == null) replica.join(user, ServerCopy(TABLES.associateWith { table -> buildList { eachPage(table, BEGINNING) { addAll(it) } } }))
        var problems: List<String>
        var tries = 0
        do {
            waits.clear()
            problems = TABLES.flatMap { push(it) }
        } while (problems.isEmpty() && waits.isEmpty() && ++tries < 3 && TABLES.any { replica.toSend(it).isNotEmpty() })   // edited meanwhile
        replica.setStuck(if (problems.isEmpty() && waits.isEmpty()) 0 else replica.editsToSend.first())
        for (table in TABLES) eachPage(table, replica.seenUpTo(table)) { replica.pulled(table, it) }
        replica.synced(now())
        return when {
            problems.isNotEmpty() -> SyncStatus.Failed("${problems.size} could not be sent. The first: ${problems.first()}")
            waits.isNotEmpty() -> SyncStatus.Failed("Everything is synced except ${inWords(waits.toList())}. For those, run supabase/update.sql once in your project: Supabase, SQL Editor")
            else -> SyncStatus.Done
        }
    }

    private suspend fun eachPage(table: Table<*>, from: String, take: suspend (List<JSONObject>) -> Unit) {
        var since = from
        while (true) {
            val rows = try { asked { changed(it, table.name, since) } } catch (e: ServerError) { if (e.noTable && table.laterName != null) return else throw e }
            if (rows.isEmpty()) return
            take(rows)
            since = rows.last().getString("updated_at")
        }
    }

    /** Returns what the server refused. */
    private suspend fun <T : Row> push(table: Table<T>): List<String> {
        val refused = mutableListOf<String>()
        // A starter row nobody has edited is sent only if it is missing, so it never overwrites an edit made elsewhere
        for ((onlyNew, rows) in replica.toSend(table).sortedByDescending { it.sync.seed }.groupBy { it.sync.seed }) for (batch in rows.chunked(BATCH)) {
            suspend fun send(some: List<T>) {
                val rows = some.map(table.toJson)
                // The project has not had the newest supabase/update.sql: leave out the last columns that came, then those before them.
                // The rest goes, and a row that has something in them waits
                val left = table.later.toMutableList()
                val without = mutableListOf<Later>()
                while (true) try {
                    asked { upsert(it, table.name, rows.map { row -> JSONObject(row.toString()).apply { without.flatMap { g -> g.columns }.forEach(::remove) } }, onlyNew) }
                    break
                } catch (e: ServerError) {
                    if (e.noTable && table.laterName != null) { waits += table.laterName; return }
                    if (!e.oldTables || left.isEmpty()) throw e
                    without += left.removeAt(left.lastIndex)
                }
                fun tellsMore(row: JSONObject, g: Later) = !g.columns.all(row::isNull)
                for (g in without) if (rows.any { tellsMore(it, g) }) waits += g.what
                replica.sent(table, some.filterIndexed { i, _ -> without.none { tellsMore(rows[i], it) } })
            }
            try {
                send(batch)
            } catch (e: ServerError) {
                if (e.code == null) throw e
                // One bad row must not hold up the others
                for (row in batch) try { send(listOf(row)) } catch (e: ServerError) { if (e.code == null) throw e; refused += "${table.name}: ${e.message}" }
            }
        }
        return refused
    }

    /** Asks with a valid sign-in, renewing it when it has run out. */
    private suspend fun <R> asked(question: suspend Supabase.(Session) -> R): R {
        val server = server()
        var session = account.session ?: throw SignedOut()
        if (session.expiresAt < now().toEpochMilli() + A_MINUTE) session = renew(server, session)
        return try {
            server.question(session)
        } catch (e: ServerError) {
            if (e.status != 401) throw e
            server.question(renew(server, session))
        }
    }

    private suspend fun renew(server: Supabase, old: Session): Session = try {
        server.refresh(old).also { account.session = it }
    } catch (e: ServerError) {
        if (e.status !in listOf(400, 401, 403, 404)) throw e
        account.session = null
        throw SignedOut()
    }

    /** "a, b and c" */
    private fun inWords(words: List<String>) = if (words.size < 2) words.joinToString() else words.dropLast(1).joinToString() + " and " + words.last()

    private companion object {
        const val BATCH = 200
        const val A_MINUTE = 60_000L
        const val BEGINNING = "1970-01-01T00:00:00Z"
    }
}
