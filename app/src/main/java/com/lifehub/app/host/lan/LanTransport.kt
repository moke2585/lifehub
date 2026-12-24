package com.lifehub.app.host.lan

import com.lifehub.pluginapi.PluginHostProtocol
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** 宿主侧统一连接抽象，便于会话管理与测试替换传输实现。 */
internal interface LanConnection {
    val handshakeHeaders: Map<String, String>

    fun sendText(payloadJson: String): Boolean

    fun startReading(
        onMessage: (String) -> Unit,
        onClosed: (Throwable?) -> Unit,
    )

    fun close()
}

internal interface LanHostTransport {
    val port: Int

    fun close()
}

internal interface LanTransport {
    fun startHost(
        port: Int,
        roomName: String,
        maxPeers: Int,
        onClient: (handshakeHeaders: Map<String, String>, connection: LanConnection) -> Unit,
        onError: (String) -> Unit,
    ): LanHostTransport

    fun connectClient(
        host: String,
        port: Int,
        playerToken: String?,
        allowLoopback: Boolean = false,
    ): Result<LanConnection>
}

/**
 * 零第三方依赖的局域网 WebSocket 传输：
 * 仅实现 RFC 6455 的握手、文本帧、分片文本、ping/pong 与 close，
 * 单条消息严格限制在 [PluginHostProtocol.MAX_LAN_MESSAGE_BYTES] 内。
 */
internal class LanWebSocketTransport(
    private val pingIntervalMs: Long = DEFAULT_PING_INTERVAL_MS,
    private val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val maxMessageBytes: Int = PluginHostProtocol.MAX_LAN_MESSAGE_BYTES,
    private val log: (String) -> Unit = {},
) : LanTransport {

    override fun startHost(
        port: Int,
        roomName: String,
        maxPeers: Int,
        onClient: (handshakeHeaders: Map<String, String>, connection: LanConnection) -> Unit,
        onError: (String) -> Unit,
    ): LanHostTransport {
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(port))
        val boundPort = server.localPort
        val closed = AtomicBoolean(false)
        val activeConnections = AtomicInteger(0)
        Thread({
            while (!closed.get() && !server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (error: SocketException) {
                    if (!closed.get()) onError("联机服务已停止：${error.message ?: "网络异常"}")
                    break
                } catch (error: Exception) {
                    if (!closed.get()) log("lan_accept_failed error=${error.message}")
                    continue
                }
                Thread({
                    handleAcceptedSocket(
                        socket = socket,
                        activeConnections = activeConnections,
                        maxPeers = maxPeers,
                        onClient = onClient,
                    )
                }, "lifehub-lan-handshake").apply { isDaemon = true }.start()
            }
        }, "lifehub-lan-accept").apply { isDaemon = true }.start()
        log("lan_host_transport_started port=$boundPort roomChars=${roomName.length}")
        return object : LanHostTransport {
            override val port: Int = boundPort
            override fun close() {
                if (closed.compareAndSet(false, true)) {
                    runCatching { server.close() }
                }
            }
        }
    }

    private fun handleAcceptedSocket(
        socket: Socket,
        activeConnections: AtomicInteger,
        maxPeers: Int,
        onClient: (Map<String, String>, LanConnection) -> Unit,
    ) {
        if (!tryReserve(activeConnections, maxPeers)) {
            rejectHttp(socket, 503, "Service Unavailable")
            return
        }
        var connection: WebSocketLanConnection? = null
        try {
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val request = LanWebSocketHandshake.readRequest(input)
            val key = request.headers["sec-websocket-key"].orEmpty()
            val valid = request.method == "GET" &&
                request.headers["upgrade"].equals("websocket", ignoreCase = true) &&
                request.headers["connection"].orEmpty().lowercase().contains("upgrade") &&
                request.headers["sec-websocket-version"] == "13" &&
                isValidWebSocketKey(key)
            if (!valid) {
                LanWebSocketHandshake.writeError(output, 400, "Bad Request")
                closeQuietly(socket)
                activeConnections.decrementAndGet()
                return
            }
            LanWebSocketHandshake.writeResponse(
                output = output,
                statusCode = 101,
                reason = "Switching Protocols",
                headers = linkedMapOf(
                    "Upgrade" to "websocket",
                    "Connection" to "Upgrade",
                    "Sec-WebSocket-Accept" to acceptKey(key),
                ),
            )
            val websocket = LanWebSocketConnection(
                socket = socket,
                input = input,
                output = output,
                maskOutgoing = false,
                maxMessageBytes = maxMessageBytes,
                pingIntervalMs = pingIntervalMs,
                idleTimeoutMs = idleTimeoutMs,
            )
            val wrapped = WebSocketLanConnection(
                websocket = websocket,
                handshakeHeaders = request.headers,
                onClosedInternal = { activeConnections.decrementAndGet() },
            )
            connection = wrapped
            onClient(request.headers, wrapped)
        } catch (error: Exception) {
            log("lan_handshake_failed error=${error.message}")
            if (connection != null) {
                connection.close()
            } else {
                activeConnections.decrementAndGet()
            }
            closeQuietly(socket)
        }
    }

    override fun connectClient(
        host: String,
        port: Int,
        playerToken: String?,
        allowLoopback: Boolean,
    ): Result<LanConnection> {
        val target = LanTransportAddressGuard.validateClientTarget(
            host = host,
            port = port,
            allowLoopback = allowLoopback,
        ).getOrElse { return Result.failure(it) }
        val socket = Socket()
        return runCatching {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(target, port), connectTimeoutMs)
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val keyBytes = ByteArray(16)
            SecureRandom().nextBytes(keyBytes)
            val key = Base64.getEncoder().encodeToString(keyBytes)
            val requestHeaders = linkedMapOf(
                "Host" to "${target.hostAddress}:$port",
                "Upgrade" to "websocket",
                "Connection" to "Upgrade",
                "Sec-WebSocket-Key" to key,
                "Sec-WebSocket-Version" to "13",
            )
            if (!playerToken.isNullOrBlank()) {
                requestHeaders["X-LifeHub-Player-Token"] = playerToken.trim()
            }
            LanWebSocketHandshake.writeRequest(output, requestHeaders)
            val response = LanWebSocketHandshake.readResponse(input)
            if (response.statusCode != 101) {
                throw IOException("连接被拒绝（HTTP ${response.statusCode}）")
            }
            if (response.headers["sec-websocket-accept"] != acceptKey(key)) {
                throw IOException("WebSocket 握手校验失败")
            }
            val websocket = LanWebSocketConnection(
                socket = socket,
                input = input,
                output = output,
                maskOutgoing = true,
                maxMessageBytes = maxMessageBytes,
                pingIntervalMs = pingIntervalMs,
                idleTimeoutMs = idleTimeoutMs,
            )
            WebSocketLanConnection(
                websocket = websocket,
                handshakeHeaders = emptyMap(),
                onClosedInternal = {},
            )
        }.onFailure {
            closeQuietly(socket)
        }
    }

    private fun tryReserve(counter: AtomicInteger, max: Int): Boolean {
        while (true) {
            val current = counter.get()
            if (current >= max) return false
            if (counter.compareAndSet(current, current + 1)) return true
        }
    }

    private fun rejectHttp(socket: Socket, code: Int, reason: String) {
        runCatching {
            val output = BufferedOutputStream(socket.getOutputStream())
            LanWebSocketHandshake.writeError(output, code, reason)
        }
        closeQuietly(socket)
    }

    private fun isValidWebSocketKey(key: String): Boolean = runCatching {
        key.isNotBlank() && Base64.getDecoder().decode(key.trim()).size == 16
    }.getOrDefault(false)

    private fun acceptKey(key: String): String {
        val sha1 = MessageDigest.getInstance("SHA-1")
        val digest = sha1.digest((key.trim() + WEBSOCKET_GUID).toByteArray(StandardCharsets.ISO_8859_1))
        return Base64.getEncoder().encodeToString(digest)
    }

    private fun closeQuietly(socket: Socket) {
        runCatching { socket.close() }
    }

    private companion object {
        const val WEBSOCKET_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        const val HANDSHAKE_TIMEOUT_MS = 8_000
        const val DEFAULT_PING_INTERVAL_MS = 15_000L
        const val DEFAULT_IDLE_TIMEOUT_MS = 45_000L
        const val DEFAULT_CONNECT_TIMEOUT_MS = 5_000
    }
}

internal class WebSocketLanConnection(
    private val websocket: LanWebSocketConnection,
    override val handshakeHeaders: Map<String, String>,
    private val onClosedInternal: () -> Unit,
) : LanConnection {

    private val closed = AtomicBoolean(false)
    private val readerStarted = AtomicBoolean(false)

    override fun sendText(payloadJson: String): Boolean {
        if (closed.get()) return false
        return websocket.sendText(payloadJson)
    }

    override fun startReading(
        onMessage: (String) -> Unit,
        onClosed: (Throwable?) -> Unit,
    ) {
        if (!readerStarted.compareAndSet(false, true)) return
        Thread({
            var error: Throwable? = null
            try {
                while (!closed.get()) {
                    val message = websocket.readText() ?: break
                    onMessage(message)
                }
            } catch (failure: Throwable) {
                error = failure
            } finally {
                closeInternal()
                onClosed(error)
            }
        }, "lifehub-lan-reader").apply { isDaemon = true }.start()
    }

    override fun close() {
        closeInternal()
    }

    private fun closeInternal() {
        if (closed.compareAndSet(false, true)) {
            websocket.close()
            onClosedInternal()
        }
    }

    internal fun sendPingForTest(): Boolean = websocket.sendPing()
}

/** RFC 6455 最小连接实现：文本帧、分片文本、ping/pong、close 与空闲超时。 */
internal class LanWebSocketConnection(
    private val socket: Socket,
    private val input: InputStream,
    private val output: OutputStream,
    private val maskOutgoing: Boolean,
    private val maxMessageBytes: Int = PluginHostProtocol.MAX_LAN_MESSAGE_BYTES,
    private val pingIntervalMs: Long = 15_000L,
    private val idleTimeoutMs: Long = 45_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) : Closeable {

    private val writeLock = Any()
    private val closed = AtomicBoolean(false)
    private val random = SecureRandom()
    @Volatile
    private var lastActivityMillis: Long = clock()

    private var fragmentedOpcode: Int? = null
    private val fragmentBuffer = ByteArrayOutputStream()

    init {
        socket.soTimeout = pingIntervalMs.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    }

    /** 阻塞读取下一条完整文本消息；连接关闭、收到 close 或协议异常时返回 null。 */
    fun readText(): String? {
        while (!closed.get()) {
            val frame = try {
                readFrame()
            } catch (_: SocketTimeoutException) {
                val now = clock()
                if (now - lastActivityMillis >= idleTimeoutMs) {
                    closeInternal(sendClose = true)
                    return null
                }
                runCatching { sendPing() }
                continue
            } catch (_: EOFException) {
                closeInternal(sendClose = false)
                return null
            } catch (_: IOException) {
                closeInternal(sendClose = false)
                return null
            }
            lastActivityMillis = clock()
            when (frame.opcode) {
                OP_TEXT -> {
                    if (fragmentedOpcode != null) {
                        failConnection(1002, "乱序的文本帧")
                        return null
                    }
                    if (frame.fin) {
                        return String(frame.payload, Charsets.UTF_8)
                    }
                    fragmentedOpcode = OP_TEXT
                    fragmentBuffer.reset()
                    fragmentBuffer.write(frame.payload)
                }

                OP_CONTINUATION -> {
                    if (fragmentedOpcode == null) {
                        failConnection(1002, "缺少起始文本帧")
                        return null
                    }
                    if (fragmentBuffer.size() + frame.payload.size > maxMessageBytes) {
                        failConnection(1009, "消息超过上限")
                        return null
                    }
                    fragmentBuffer.write(frame.payload)
                    if (frame.fin) {
                        val payload = fragmentBuffer.toByteArray()
                        fragmentedOpcode = null
                        fragmentBuffer.reset()
                        return String(payload, Charsets.UTF_8)
                    }
                }

                OP_PING -> runCatching { writeFrameLocked(OP_PONG, frame.payload) }
                OP_PONG -> Unit
                OP_CLOSE -> {
                    runCatching {
                        synchronized(writeLock) {
                            writeFrameLocked(OP_CLOSE, frame.payload.copyOfRange(0, minOf(2, frame.payload.size)))
                        }
                    }
                    closeInternal(sendClose = false)
                    return null
                }

                else -> {
                    failConnection(1003, "仅支持文本消息")
                    return null
                }
            }
        }
        return null
    }

    fun sendText(text: String): Boolean {
        if (closed.get()) return false
        val payload = text.toByteArray(Charsets.UTF_8)
        if (payload.size > maxMessageBytes) return false
        return synchronized(writeLock) {
            if (closed.get()) {
                false
            } else {
                runCatching {
                    writeFrameLocked(OP_TEXT, payload)
                    true
                }.getOrElse {
                    closeInternal(sendClose = false)
                    false
                }
            }
        }
    }

    internal fun sendPing(): Boolean = synchronized(writeLock) {
        if (closed.get()) false else runCatching {
            writeFrameLocked(OP_PING, ByteArray(0))
            true
        }.getOrDefault(false)
    }

    private fun readFrame(): Frame {
        val first = input.read()
        if (first < 0) throw EOFException("连接已关闭")
        val second = input.read()
        if (second < 0) throw EOFException("连接已关闭")
        val fin = (first and 0x80) != 0
        val opcode = first and 0x0F
        val masked = (second and 0x80) != 0
        var length = (second and 0x7F).toLong()
        if (length == 126L) {
            val extended = ByteArray(2)
            readFully(extended)
            length = ((extended[0].toLong() and 0xFF) shl 8) or (extended[1].toLong() and 0xFF)
        } else if (length == 127L) {
            val extended = ByteArray(8)
            readFully(extended)
            var value = 0L
            for (index in extended.indices) {
                value = (value shl 8) or (extended[index].toLong() and 0xFF)
            }
            if (value < 0L) {
                failConnection(1002, "帧长度非法")
                throw IOException("帧长度非法")
            }
            length = value
        }
        val isControl = opcode >= 0x8
        val limit = if (isControl) 125L else maxMessageBytes.toLong()
        if (length < 0L || length > limit) {
            failConnection(if (length > maxMessageBytes) 1009 else 1002, "帧长度超过上限")
            throw IOException("WebSocket 帧超过上限")
        }
        if (isControl && !fin) {
            failConnection(1002, "控制帧不能分片")
            throw IOException("控制帧不能分片")
        }
        val expectedMasked = !maskOutgoing
        if (masked != expectedMasked) {
            failConnection(1002, "帧掩码不符合协议")
            throw IOException("帧掩码不符合协议")
        }
        val mask = if (masked) ByteArray(4).also { readFully(it) } else null
        val payload = ByteArray(length.toInt())
        if (payload.isNotEmpty()) readFully(payload)
        if (mask != null) {
            for (index in payload.indices) {
                payload[index] = (payload[index].toInt() xor mask[index % 4].toInt()).toByte()
            }
        }
        return Frame(fin, opcode, payload)
    }

    private fun readFully(target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read < 0) throw EOFException("连接已关闭")
            offset += read
        }
    }

    private fun writeFrameLocked(opcode: Int, payload: ByteArray) {
        val header = ByteArrayOutputStream()
        header.write(0x80 or opcode)
        val maskBit = if (maskOutgoing) 0x80 else 0
        val length = payload.size
        when {
            length <= 125 -> header.write(maskBit or length)
            length <= 0xFFFF -> {
                header.write(maskBit or 126)
                header.write((length shr 8) and 0xFF)
                header.write(length and 0xFF)
            }

            else -> {
                header.write(maskBit or 127)
                for (shift in 56 downTo 0 step 8) {
                    header.write(((length.toLong() shr shift) and 0xFF).toInt())
                }
            }
        }
        val body = if (maskOutgoing) {
            val mask = ByteArray(4)
            random.nextBytes(mask)
            header.write(mask)
            ByteArray(length) { index ->
                (payload[index].toInt() xor mask[index % 4].toInt()).toByte()
            }
        } else {
            payload
        }
        output.write(header.toByteArray())
        if (body.isNotEmpty()) output.write(body)
        output.flush()
    }

    private fun failConnection(code: Int, reason: String) {
        if (closed.compareAndSet(false, true)) {
            runCatching {
                synchronized(writeLock) {
                    writeFrameLocked(OP_CLOSE, closePayload(code, reason))
                }
            }
            runCatching { socket.close() }
        }
    }

    private fun closeInternal(sendClose: Boolean) {
        if (!closed.compareAndSet(false, true)) return
        if (sendClose) {
            runCatching {
                synchronized(writeLock) {
                    writeFrameLocked(OP_CLOSE, closePayload(1000, ""))
                }
            }
        }
        runCatching { socket.close() }
    }

    private fun closePayload(code: Int, reason: String): ByteArray {
        val reasonBytes = reason.toByteArray(Charsets.UTF_8).let {
            if (it.size > 123) it.copyOf(123) else it
        }
        return ByteArray(2 + reasonBytes.size).also { bytes ->
            bytes[0] = ((code shr 8) and 0xFF).toByte()
            bytes[1] = (code and 0xFF).toByte()
            reasonBytes.copyInto(bytes, destinationOffset = 2)
        }
    }

    override fun close() {
        closeInternal(sendClose = true)
    }

    private data class Frame(
        val fin: Boolean,
        val opcode: Int,
        val payload: ByteArray,
    )

    private companion object {
        const val OP_CONTINUATION = 0x0
        const val OP_TEXT = 0x1
        const val OP_CLOSE = 0x8
        const val OP_PING = 0x9
        const val OP_PONG = 0xA
    }
}

/** HTTP 升级握手解析与响应。 */
internal object LanWebSocketHandshake {

    private const val MAX_HEAD_BYTES = 8 * 1024

    data class Request(
        val method: String,
        val target: String,
        val headers: Map<String, String>,
    )

    data class Response(
        val statusCode: Int,
        val headers: Map<String, String>,
    )

    fun readRequest(input: InputStream): Request {
        val head = readHead(input)
        val lines = head.split("\r\n")
        val requestLine = lines.firstOrNull()?.split(' ') ?: throw IOException("握手请求为空")
        if (requestLine.size < 3) throw IOException("握手请求行不合法")
        val headers = parseHeaders(lines.drop(1))
        return Request(
            method = requestLine[0].uppercase(),
            target = requestLine[1],
            headers = headers,
        )
    }

    fun readResponse(input: InputStream): Response {
        val head = readHead(input)
        val lines = head.split("\r\n")
        val statusLine = lines.firstOrNull()?.split(' ') ?: throw IOException("握手响应为空")
        if (statusLine.size < 2) throw IOException("握手响应行不合法")
        val code = statusLine[1].toIntOrNull() ?: throw IOException("握手响应状态码不合法")
        return Response(code, parseHeaders(lines.drop(1)))
    }

    fun writeRequest(output: OutputStream, headers: Map<String, String>) {
        val builder = StringBuilder("GET / HTTP/1.1\r\n")
        headers.forEach { (name, value) ->
            validateHeader(name, value)
            builder.append(name).append(": ").append(value).append("\r\n")
        }
        builder.append("\r\n")
        output.write(builder.toString().toByteArray(StandardCharsets.ISO_8859_1))
        output.flush()
    }

    fun writeResponse(
        output: OutputStream,
        statusCode: Int,
        reason: String,
        headers: Map<String, String>,
    ) {
        val builder = StringBuilder("HTTP/1.1 $statusCode $reason\r\n")
        headers.forEach { (name, value) ->
            validateHeader(name, value)
            builder.append(name).append(": ").append(value).append("\r\n")
        }
        builder.append("\r\n")
        output.write(builder.toString().toByteArray(StandardCharsets.ISO_8859_1))
        output.flush()
    }

    fun writeError(output: OutputStream, statusCode: Int, reason: String) {
        val payload = "$statusCode $reason\n".toByteArray(StandardCharsets.UTF_8)
        val head = "HTTP/1.1 $statusCode $reason\r\n" +
            "Connection: close\r\n" +
            "Content-Type: text/plain; charset=utf-8\r\n" +
            "Content-Length: ${payload.size}\r\n\r\n"
        runCatching {
            output.write(head.toByteArray(StandardCharsets.ISO_8859_1))
            output.write(payload)
            output.flush()
        }
    }

    private fun readHead(input: InputStream): String {
        val buffer = ByteArrayOutputStream()
        var matched = 0
        val terminator = byteArrayOf(13, 10, 13, 10)
        while (buffer.size() < MAX_HEAD_BYTES) {
            val value = input.read()
            if (value < 0) throw EOFException("握手数据不完整")
            buffer.write(value)
            if (value.toByte() == terminator[matched]) {
                matched += 1
                if (matched == terminator.size) {
                    return String(buffer.toByteArray(), StandardCharsets.ISO_8859_1)
                        .removeSuffix("\r\n\r\n")
                }
            } else {
                matched = if (value.toByte() == terminator[0]) 1 else 0
            }
        }
        throw IOException("握手请求头过大")
    }

    private fun parseHeaders(lines: List<String>): Map<String, String> {
        val headers = linkedMapOf<String, String>()
        lines.forEach { line ->
            if (line.isBlank()) return@forEach
            val colon = line.indexOf(':')
            if (colon <= 0) return@forEach
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            if (name.isNotEmpty()) {
                headers[name] = headers[name]?.let { "$it, $value" } ?: value
            }
        }
        return headers
    }

    private fun validateHeader(name: String, value: String) {
        require(name.isNotBlank() && name.none { it == '\r' || it == '\n' || it == ':' }) {
            "非法 HTTP 头名称"
        }
        require(value.none { it == '\r' || it == '\n' }) { "非法 HTTP 头取值" }
    }
}
