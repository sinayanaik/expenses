package io.github.sinayanaik.expenses

import io.github.sinayanaik.expenses.sync.Answer
import io.github.sinayanaik.expenses.sync.RealHttp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** What goes over the wire, and what comes back from it. */
class RealHttpTest {
    /** Answers one request with [answer] and hands over what was asked. */
    private fun ask(answer: String, method: String = "POST", body: String? = "[1]"): Pair<Answer, String> = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
        var asked = ""
        val serving = thread {
            server.accept().use { s ->
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) head.append(s.getInputStream().read().toChar())
                val length = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                asked = "$head${s.getInputStream().readNBytes(length).decodeToString()}"
                s.getOutputStream().write(answer.toByteArray())
            }
        }
        val got = runBlocking { RealHttp.send(method, "http://127.0.0.1:${server.localPort}/rest/v1/x?a=b", mapOf("apikey" to "k", "Prefer" to "return=minimal"), body) }
        serving.join()
        got to asked
    }

    private fun answer(status: String, body: String, vararg headers: String) =
        (listOf("HTTP/1.1 $status", "Content-Length: ${body.toByteArray().size}", "Connection: close") + headers).joinToString("\r\n") + "\r\n\r\n" + body

    @Test fun sendsAndReads() {
        val (got, asked) = ask(answer("201 Created", "नमस्ते 🪔"), body = "[\"₹\"]")
        assertEquals(201 to "नमस्ते 🪔", got.status to got.body)
        assertTrue(asked, asked.startsWith("POST /rest/v1/x?a=b HTTP/1.1") && "apikey: k" in asked && asked.endsWith("[\"₹\"]"))
        assertEquals("GET", ask(answer("200 OK", "[]"), "GET", null).second.substringBefore(' '))
    }

    @Test fun aRefusalIsAnAnswerAndNotALostConnection() {
        for (status in listOf("400 Bad Request", "401 Unauthorized", "403 Forbidden", "409 Conflict", "500 Oops"))
            assertEquals(status.take(3).toInt() to "{\"message\":\"no\"}", ask(answer(status, "{\"message\":\"no\"}")).first.let { it.status to it.body })
        assertEquals(204 to "", ask("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n").first.let { it.status to it.body })
    }

    @Test fun yourEntriesGoNowhereElse() = assertEquals(307, ask(answer("307 Temporary Redirect", "", "Location: http://127.0.0.1:1/")).first.status)

    @Test fun noServerIsAnIOException() {
        val port = ServerSocket(0).use { it.localPort }
        assertThrows(IOException::class.java) { runBlocking { RealHttp.send("GET", "http://127.0.0.1:$port/", emptyMap(), null) } }
    }
}
