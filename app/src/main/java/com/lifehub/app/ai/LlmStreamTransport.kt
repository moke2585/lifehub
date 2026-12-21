package com.lifehub.app.ai

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 流式 HTTP 传输：逐行回调服务端推送的数据行。
 *
 * 与 [LlmHttpTransport] 并列，便于测试用 lambda 伪造；[LlmHttpResponse.body] 只在非 2xx 时带错误体，
 * 供调用方判断状态，错误体不进入界面与日志。
 */
fun interface LlmStreamTransport {
    fun stream(
        url: String,
        headers: Map<String, String>,
        body: ByteArray,
        timeoutMs: Int,
        stopped: () -> Boolean,
        onLine: (String) -> Unit,
    ): LlmHttpResponse
}

/**
 * 最小 SSE 传输实现。
 *
 * 不能用读超时轮询「停止生成」：首包或相邻分片的间隔经常超过 1 秒，过小的 SO_TIMEOUT
 * 在 Android 的 HttpURLConnection 实现上会把底层流标记为已结束，导致长思考或网络抖动时
 * 流被提前截断。这里由监视线程按「停止信号」与「空闲超时」断开阻塞读；读超时只兜底
 * 极端情况，不参与轮询。
 *
 * 仍按字节读取并自行累积换行：不能用 `BufferedReader.readLine()`，否则读超时抛异常会丢掉半行，
 * 导致跨 TCP 分片的 JSON 或被拆包的多字节字符损坏。不跟随重定向，避免密钥被带到其它主机。
 */
class HttpUrlLlmStreamTransport(
    private val maxBytes: Int = MAX_STREAM_BYTES,
    private val idleTimeoutMs: Int = DEFAULT_IDLE_TIMEOUT_MS,
    private val pollIntervalMs: Int = POLL_INTERVAL_MS,
) : LlmStreamTransport {

    override fun stream(
        url: String,
        headers: Map<String, String>,
        body: ByteArray,
        timeoutMs: Int,
        stopped: () -> Boolean,
        onLine: (String) -> Unit,
    ): LlmHttpResponse {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        val finished = AtomicBoolean(false)
        val headersReceived = AtomicBoolean(false)
        val idleTimedOut = AtomicBoolean(false)
        val lastActivity = AtomicLong(System.nanoTime())
        var watcher: Thread? = null
        return try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = timeoutMs
            // 读超时取请求超时与空闲超时的较大者；连接建立后再改 readTimeout 在部分实现上不生效，
            // 精确的停止与空闲判定都交给下方监视线程。
            connection.readTimeout = maxOf(timeoutMs, idleTimeoutMs)
            connection.doOutput = true
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }

            // 监视线程：用户点「停止生成」或有响应头后长时间没有新数据时，断开阻塞中的连接读取。
            watcher = Thread({
                try {
                    while (!finished.get()) {
                        if (stopped()) {
                            runCatching { connection.disconnect() }
                            return@Thread
                        }
                        val idleMs = (System.nanoTime() - lastActivity.get()) / 1_000_000L
                        if (headersReceived.get() && idleMs >= idleTimeoutMs) {
                            idleTimedOut.set(true)
                            runCatching { connection.disconnect() }
                            return@Thread
                        }
                        Thread.sleep(pollIntervalMs.toLong().coerceAtLeast(MIN_POLL_INTERVAL_MS))
                    }
                } catch (_: InterruptedException) {
                    // 请求正常结束或被取消
                }
            }, "lifehub-llm-stream-stop").apply {
                isDaemon = true
                start()
            }

            connection.outputStream.use { it.write(body) }

            val status = connection.responseCode
            if (status !in 200..299) {
                return LlmHttpResponse(status, readErrorBody(connection.errorStream))
            }
            headersReceived.set(true)
            lastActivity.set(System.nanoTime())
            readLines(connection.inputStream, stopped, idleTimedOut, lastActivity, onLine)
            LlmHttpResponse(status, null)
        } finally {
            finished.set(true)
            watcher?.interrupt()
            connection.disconnect()
        }
    }

    private fun readLines(
        input: InputStream,
        stopped: () -> Boolean,
        idleTimedOut: AtomicBoolean,
        lastActivity: AtomicLong,
        onLine: (String) -> Unit,
    ) {
        input.use { stream ->
            val buffer = ByteArray(8 * 1024)
            val pending = ByteArrayOutputStream()
            var total = 0
            while (true) {
                if (stopped()) return
                val read = try {
                    stream.read(buffer)
                } catch (timeout: SocketTimeoutException) {
                    if (stopped()) return
                    throw IOException("流式响应空闲超时", timeout)
                } catch (error: IOException) {
                    // 停止生成或监视线程判定空闲超时时会断开连接，打断阻塞读。
                    if (stopped()) return
                    if (idleTimedOut.get()) throw IOException("流式响应空闲超时", error)
                    throw error
                }
                if (read < 0) break
                lastActivity.set(System.nanoTime())
                total += read
                if (total > maxBytes) throw IOException("流式响应超过上限")
                var start = 0
                for (index in 0 until read) {
                    if (buffer[index] != NEWLINE) continue
                    pending.write(buffer, start, index - start)
                    onLine(decodeLine(pending))
                    pending.reset()
                    start = index + 1
                }
                if (start < read) pending.write(buffer, start, read - start)
            }
            if (pending.size() > 0) onLine(decodeLine(pending))
        }
    }

    private fun decodeLine(pending: ByteArrayOutputStream): String {
        val bytes = pending.toByteArray()
        val length = if (bytes.isNotEmpty() && bytes.last() == CARRIAGE_RETURN) {
            bytes.size - 1
        } else {
            bytes.size
        }
        return String(bytes, 0, length, Charsets.UTF_8)
    }

    private fun readErrorBody(stream: InputStream?): String? {
        if (stream == null) return null
        return stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_ERROR_BYTES) break
                output.write(buffer, 0, read)
            }
            String(output.toByteArray(), Charsets.UTF_8)
        }
    }

    private companion object {
        const val MAX_STREAM_BYTES = 4 * 1024 * 1024
        const val MAX_ERROR_BYTES = 64 * 1024
        const val POLL_INTERVAL_MS = 100
        const val MIN_POLL_INTERVAL_MS = 10L
        const val DEFAULT_IDLE_TIMEOUT_MS = 60_000
        const val NEWLINE = '\n'.code.toByte()
        const val CARRIAGE_RETURN = '\r'.code.toByte()
    }
}
