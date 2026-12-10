package com.lifehub.app.ai

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI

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
 * 按字节读取并自行累积换行：不能用 `BufferedReader.readLine()`，否则读超时抛异常会丢掉半行，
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
        return try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = timeoutMs
            // 读超时只用于轮询「停止生成」，不能沿用整体超时，否则长回答会被误杀。
            connection.readTimeout = pollIntervalMs
            connection.doOutput = true
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.outputStream.use { it.write(body) }

            val status = connection.responseCode
            if (status !in 200..299) {
                return LlmHttpResponse(status, readErrorBody(connection.errorStream))
            }
            readLines(connection.inputStream, stopped, onLine)
            LlmHttpResponse(status, null)
        } finally {
            connection.disconnect()
        }
    }

    private fun readLines(
        input: InputStream,
        stopped: () -> Boolean,
        onLine: (String) -> Unit,
    ) {
        input.use { stream ->
            val buffer = ByteArray(8 * 1024)
            val pending = ByteArrayOutputStream()
            var total = 0
            var idleMs = 0
            while (true) {
                if (stopped()) return
                val read = try {
                    stream.read(buffer)
                } catch (_: SocketTimeoutException) {
                    idleMs += pollIntervalMs
                    if (idleMs >= idleTimeoutMs) throw IOException("流式响应空闲超时")
                    continue
                }
                if (read < 0) break
                idleMs = 0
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
        const val POLL_INTERVAL_MS = 1_000
        const val DEFAULT_IDLE_TIMEOUT_MS = 60_000
        const val NEWLINE = '\n'.code.toByte()
        const val CARRIAGE_RETURN = '\r'.code.toByte()
    }
}
