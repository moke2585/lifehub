package com.lifehub.app.ai

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 流式传输：跨 TCP 分片按行还原、取消轮询、非 2xx 与空闲超时。 */
class HttpUrlLlmStreamTransportTest {

    private class TestServer(
        private val statusLine: String,
        private val contentType: String,
        private val chunks: List<ByteArray>,
        private val holdAfterChunksMs: Long = 0,
        private val delayBeforeChunkMs: Long = 0,
    ) {
        private val serverSocket = ServerSocket(0)
        private val done = CountDownLatch(1)

        val port: Int get() = serverSocket.localPort

        fun start(): TestServer {
            thread(isDaemon = true) {
                try {
                    serverSocket.accept().use { client ->
                        drainRequest(client)
                        val output = client.getOutputStream()
                        output.write(
                            (
                                "HTTP/1.1 $statusLine\r\n" +
                                    "Content-Type: $contentType\r\n" +
                                    "Connection: close\r\n\r\n"
                                ).toByteArray(Charsets.UTF_8),
                        )
                        output.flush()
                        if (delayBeforeChunkMs > 0) Thread.sleep(delayBeforeChunkMs)
                        chunks.forEach { chunk ->
                            output.write(chunk)
                            output.flush()
                        }
                        if (holdAfterChunksMs > 0) Thread.sleep(holdAfterChunksMs)
                    }
                } catch (_: Exception) {
                    // 测试结束或对端断开时忽略
                } finally {
                    done.countDown()
                    runCatching { serverSocket.close() }
                }
            }
            return this
        }

        fun close() {
            runCatching { serverSocket.close() }
            done.await(2, TimeUnit.SECONDS)
        }

        private fun drainRequest(client: Socket) {
            val input = client.getInputStream()
            val header = ByteArrayOutputStream()
            var tail = 0
            var count = 0
            while (true) {
                val byte = input.read()
                if (byte < 0) return
                header.write(byte)
                tail = (tail shl 8) or byte
                count++
                if (count >= 4 && tail == CRLF_CRLF) break
            }
            val headerText = header.toString(Charsets.UTF_8.name())
            val contentLength = CONTENT_LENGTH.find(headerText)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
                ?: 0
            var remaining = contentLength
            val buffer = ByteArray(1024)
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (read < 0) break
                remaining -= read
            }
        }

        private companion object {
            const val CRLF_CRLF = 0x0D0A0D0A
            val CONTENT_LENGTH = Regex("(?i)content-length:\\s*(\\d+)")
        }
    }

    private fun url(port: Int): String = "http://127.0.0.1:$port/v1/chat/completions"

    private val headers = mapOf("Content-Type" to "application/json")

    private val body = "{}".toByteArray(Charsets.UTF_8)

    @Test
    fun readsLinesAcrossChunkBoundaries() {
        val text = "data: {\"a\":\"中文\"}\n\ndata: [DONE]\n"
        val bytes = text.toByteArray(Charsets.UTF_8)
        // 第一刀落在多字节字符中间，第二刀落在半行中间
        val firstSplit = text.substringBefore("中").toByteArray(Charsets.UTF_8).size + 1
        val secondSplit = bytes.size - 5
        val server = TestServer(
            statusLine = "200 OK",
            contentType = "text/event-stream",
            chunks = listOf(
                bytes.copyOfRange(0, firstSplit),
                bytes.copyOfRange(firstSplit, secondSplit),
                bytes.copyOfRange(secondSplit, bytes.size),
            ),
        ).start()

        val lines = mutableListOf<String>()
        val response = HttpUrlLlmStreamTransport().stream(
            url = url(server.port),
            headers = headers,
            body = body,
            timeoutMs = 5_000,
            stopped = { false },
            onLine = { lines += it },
        )
        server.close()

        assertEquals(200, response.status)
        assertEquals(listOf("data: {\"a\":\"中文\"}", "", "data: [DONE]"), lines)
    }

    @Test
    fun stopsWithinPollInterval() {
        val server = TestServer(
            statusLine = "200 OK",
            contentType = "text/event-stream",
            chunks = listOf("data: {\"x\":1}\n".toByteArray(Charsets.UTF_8)),
            holdAfterChunksMs = 5_000,
        ).start()

        val lines = mutableListOf<String>()
        val started = System.currentTimeMillis()
        val response = HttpUrlLlmStreamTransport().stream(
            url = url(server.port),
            headers = headers,
            body = body,
            timeoutMs = 5_000,
            stopped = { lines.isNotEmpty() },
            onLine = { lines += it },
        )
        val elapsed = System.currentTimeMillis() - started
        server.close()

        assertEquals(200, response.status)
        assertEquals(listOf("data: {\"x\":1}"), lines)
        assertTrue("停止应在轮询间隔内生效，实际 $elapsed ms", elapsed < 3_000)
    }

    @Test
    fun slowFirstChunkWithinIdleTimeoutIsNotCutByPollInterval() {
        val server = TestServer(
            statusLine = "200 OK",
            contentType = "text/event-stream",
            chunks = listOf(
                "data: {\"x\":1}\n".toByteArray(Charsets.UTF_8),
                "data: {\"x\":2}\n".toByteArray(Charsets.UTF_8),
            ),
            // 首包前停顿超过 1 秒：旧实现用 1 秒读超时轮询停止，会把这种常见停顿误判成流结束。
            delayBeforeChunkMs = 1_300,
        ).start()

        val lines = mutableListOf<String>()
        val response = HttpUrlLlmStreamTransport(
            idleTimeoutMs = 8_000,
            pollIntervalMs = 100,
        ).stream(
            url = url(server.port),
            headers = headers,
            body = body,
            timeoutMs = 5_000,
            stopped = { false },
            onLine = { lines += it },
        )
        server.close()

        assertEquals(200, response.status)
        assertEquals(listOf("data: {\"x\":1}", "data: {\"x\":2}"), lines)
    }

    @Test
    fun returnsStatusAndErrorBodyWithoutDataLines() {
        val server = TestServer(
            statusLine = "401 Unauthorized",
            contentType = "application/json",
            chunks = listOf("{\"error\":{\"message\":\"bad key\"}}".toByteArray(Charsets.UTF_8)),
        ).start()

        val lines = mutableListOf<String>()
        val response = HttpUrlLlmStreamTransport().stream(
            url = url(server.port),
            headers = headers,
            body = body,
            timeoutMs = 5_000,
            stopped = { false },
            onLine = { lines += it },
        )
        server.close()

        assertEquals(401, response.status)
        assertTrue(lines.isEmpty())
        assertTrue(response.body.orEmpty().contains("bad key"))
    }

    @Test
    fun failsWhenStreamIdlesTooLong() {
        val server = TestServer(
            statusLine = "200 OK",
            contentType = "text/event-stream",
            chunks = emptyList(),
            holdAfterChunksMs = 3_000,
        ).start()

        try {
            HttpUrlLlmStreamTransport(idleTimeoutMs = 200, pollIntervalMs = 50).stream(
                url = url(server.port),
                headers = headers,
                body = body,
                timeoutMs = 5_000,
                stopped = { false },
                onLine = {},
            )
            fail("空闲超过上限应抛出 IOException")
        } catch (error: IOException) {
            assertTrue(error.message.orEmpty().contains("空闲"))
        } finally {
            server.close()
        }
    }
}
