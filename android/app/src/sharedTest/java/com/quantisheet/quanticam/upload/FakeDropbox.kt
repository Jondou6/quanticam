package com.quantisheet.quanticam.upload

import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A stand-in for Dropbox: a tiny HTTP server that answers the way [reply] says and remembers what it was sent. */
class FakeDropbox(private val reply: (Seen) -> Pair<Int, String>) : AutoCloseable {
    class Seen(val path: String, val headers: Map<String, String>, val body: ByteArray) { val text get() = String(body) }

    val seen = CopyOnWriteArrayList<Seen>()
    private val socket = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    private val base = "http://127.0.0.1:${socket.localPort}"
    val hosts = Dropbox.Hosts(base, base, base)

    init { thread(isDaemon = true) { while (!socket.isClosed) try { val s = socket.accept(); thread(isDaemon = true) { s.use(::answer) } } catch (_: java.io.IOException) {} } }

    private fun answer(s: Socket) {
        val input = s.getInputStream().buffered()
        fun line() = buildString { while (true) { val b = input.read(); if (b < 0 || b == '\n'.code) break; if (b != '\r'.code) append(b.toChar()) } }
        val path = line().split(" ").getOrNull(1) ?: return
        val headers = generateSequence { line().ifEmpty { null } }.associate { it.substringBefore(":").lowercase() to it.substringAfter(":").trim() }
        val body = ByteArray(headers["content-length"]?.toInt() ?: 0); var n = 0
        while (n < body.size) { val r = input.read(body, n, body.size - n); if (r < 0) return; n += r }
        val got = Seen(path, headers, body); seen += got
        val (code, text) = reply(got); val out = text.toByteArray()
        s.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
    }

    override fun close() = socket.close()
}
