package uz.droidxscript.bridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class HttpBridgeModuleTest {

    @Test
    fun httpRequest_handlesGetPost404SizeLimitTimeoutAndInvalidSchemes() = runTest {
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    thread(isDaemon = true) {
                        runCatching {
                            socket.use { s ->
                                val reader = s.getInputStream().bufferedReader(Charsets.UTF_8)
                                val requestLine = reader.readLine() ?: return@use
                                val parts = requestLine.split(" ")
                                val method = parts.getOrElse(0) { "GET" }
                                val path = parts.getOrElse(1) { "/" }
                                var contentLength = 0
                                var testHeader = ""
                                while (true) {
                                    val hdr = reader.readLine() ?: break
                                    if (hdr.isEmpty()) break
                                    if (hdr.startsWith("Content-Length:", ignoreCase = true)) {
                                        contentLength = hdr.substringAfter(":").trim().toIntOrNull() ?: 0
                                    } else if (hdr.startsWith("X-Test-Header:", ignoreCase = true)) {
                                        testHeader = hdr.substringAfter(":").trim()
                                    }
                                }
                                val reqBody = if (contentLength > 0) {
                                    val buf = CharArray(contentLength)
                                    var read = 0
                                    while (read < contentLength) {
                                        val r = reader.read(buf, read, contentLength - read)
                                        if (r < 0) break
                                        read += r
                                    }
                                    String(buf, 0, read)
                                } else {
                                    ""
                                }

                                val (statusLine, bodyBytes) = when (path) {
                                    "/echo" -> "200 OK" to JSONObject()
                                        .put("method", method)
                                        .put("header", testHeader)
                                        .put("body", reqBody)
                                        .toString()
                                        .toByteArray(Charsets.UTF_8)
                                    "/missing" -> "404 Not Found" to "not found".toByteArray(Charsets.UTF_8)
                                    "/empty404" -> "404 Not Found" to ByteArray(0)
                                    "/large" -> "200 OK" to ByteArray(1024) { 'a'.code.toByte() }
                                    "/slow" -> {
                                        Thread.sleep(350)
                                        "200 OK" to "late".toByteArray(Charsets.UTF_8)
                                    }
                                    "/hang" -> {
                                        Thread.sleep(5000)
                                        "200 OK" to "late".toByteArray(Charsets.UTF_8)
                                    }
                                    else -> "200 OK" to ByteArray(0)
                                }

                                val out = s.getOutputStream()
                                out.write(
                                    ("HTTP/1.1 $statusLine\r\n" +
                                        "Content-Type: application/json\r\n" +
                                        "Content-Length: ${bodyBytes.size}\r\n" +
                                        "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                                )
                                out.write(bodyBytes)
                                out.flush()
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // Server closed
            }
        }

        try {
            val module = HttpBridgeModule(maxRequestBytes = 512, maxResponseBytes = 512)
            val dispatcher = BridgeDispatcher(listOf(module))
            val ctx = BridgeContext("test", "s1")

            // POST with headers & body
            val postResp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "1",
                        "http.request",
                        JSONObject()
                            .put("url", "http://127.0.0.1:$port/echo")
                            .put("method", "POST")
                            .put("headers", JSONObject().put("X-Test-Header", "droidx"))
                            .put("body", """{"hello":"world"}"""),
                    ),
                    ctx,
                )
            )
            assertTrue(postResp.getBoolean("success"))
            val resObj = postResp.getJSONObject("result")
            assertEquals(200, resObj.getInt("status"))
            assertTrue(resObj.getBoolean("ok"))
            val bodyJson = JSONObject(resObj.getString("body"))
            assertEquals("POST", bodyJson.getString("method"))
            assertEquals("droidx", bodyJson.getString("header"))
            assertEquals("""{"hello":"world"}""", bodyJson.getString("body"))

            // base64 responseType
            val b64Resp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "2",
                        "http.request",
                        JSONObject()
                            .put("url", "http://127.0.0.1:$port/missing")
                            .put("responseType", "base64"),
                    ),
                    ctx,
                )
            )
            assertTrue(b64Resp.getBoolean("success"))
            assertEquals(404, b64Resp.getJSONObject("result").getInt("status"))
            assertFalse(b64Resp.getJSONObject("result").getBoolean("ok"))
            val decoded = Base64.getDecoder().decode(b64Resp.getJSONObject("result").getString("bodyBase64"))
            assertEquals("not found", decoded.toString(Charsets.UTF_8))

            // Oversized response rejected
            val largeResp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "3",
                        "http.request",
                        JSONObject().put("url", "http://127.0.0.1:$port/large"),
                    ),
                    ctx,
                )
            )
            assertFalse(largeResp.getBoolean("success"))
            assertEquals(BridgeErrorCode.RESOURCE_LIMIT_EXCEEDED.name, largeResp.getJSONObject("error").getString("code"))

            // Timeout mapped to TIMEOUT
            val slowResp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "4",
                        "http.request",
                        JSONObject().put("url", "http://127.0.0.1:$port/slow").put("timeoutMs", 120),
                    ),
                    ctx,
                )
            )
            assertFalse(slowResp.getBoolean("success"))
            assertEquals(BridgeErrorCode.TIMEOUT.name, slowResp.getJSONObject("error").getString("code"))

            // Disallowed scheme rejected
            val fileResp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "5",
                        "http.request",
                        JSONObject().put("url", "file:///etc/passwd"),
                    ),
                    ctx,
                )
            )
            assertFalse(fileResp.getBoolean("success"))
            assertEquals(BridgeErrorCode.INVALID_ARGS.name, fileResp.getJSONObject("error").getString("code"))

            // Empty-body 404 returns cleanly instead of throwing FileNotFoundException / NETWORK_ERROR
            val empty404 = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "6",
                        "http.request",
                        JSONObject().put("url", "http://127.0.0.1:$port/empty404"),
                    ),
                    ctx,
                )
            )
            assertTrue("Expected empty 404 to succeed cleanly, got $empty404", empty404.getBoolean("success"))
            assertEquals(404, empty404.getJSONObject("result").getInt("status"))
            assertFalse(empty404.getJSONObject("result").getBoolean("ok"))
            assertEquals("", empty404.getJSONObject("result").getString("body"))

            // GET with body is rejected cleanly
            val getWithBody = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "7",
                        "http.request",
                        JSONObject()
                            .put("url", "http://127.0.0.1:$port/echo")
                            .put("method", "GET")
                            .put("body", "nope"),
                    ),
                    ctx,
                )
            )
            assertFalse(getWithBody.getBoolean("success"))
            assertEquals(BridgeErrorCode.INVALID_ARGS.name, getWithBody.getJSONObject("error").getString("code"))

            // CRLF header injection is rejected
            val crlfHeader = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "8",
                        "http.request",
                        JSONObject()
                            .put("url", "http://127.0.0.1:$port/echo")
                            .put("headers", JSONObject().put("X-Bad", "ok\r\nX-Injected: yes")),
                    ),
                    ctx,
                )
            )
            assertFalse(crlfHeader.getBoolean("success"))
            assertEquals(BridgeErrorCode.INVALID_ARGS.name, crlfHeader.getJSONObject("error").getString("code"))

            // Coroutine cancellation interrupts a blocked HTTP request promptly
            val startMs = System.currentTimeMillis()
            val hangJob = async(Dispatchers.Default) {
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "9",
                        "http.request",
                        JSONObject().put("url", "http://127.0.0.1:$port/hang").put("timeoutMs", 10_000),
                    ),
                    ctx,
                )
            }
            withContext(Dispatchers.Default) { delay(80) }
            hangJob.cancel()
            hangJob.join()
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue("Expected fast HTTP cancellation (<2500ms), took ${elapsedMs}ms", elapsedMs < 2500)
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun httpRequest_handlesRedirectsSafely_honorsFlagStripsCrossOriginAuthAndBlocksUnsafeTargets() = runTest {
        val serverA = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val serverB = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val portA = serverA.localPort
        val portB = serverB.localPort

        fun startRedirectServer(server: ServerSocket): Thread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    thread(isDaemon = true) {
                        runCatching {
                            socket.use { s ->
                                val reader = s.getInputStream().bufferedReader(Charsets.US_ASCII)
                                val requestLine = reader.readLine() ?: return@use
                                val path = requestLine.split(" ").getOrElse(1) { "/" }
                                var authHeader = ""
                                while (true) {
                                    val hdr = reader.readLine() ?: break
                                    if (hdr.isEmpty()) break
                                    if (hdr.startsWith("Authorization:", ignoreCase = true)) {
                                        authHeader = hdr.substringAfter(":").trim()
                                    }
                                }

                                val out = s.getOutputStream()
                                when (path) {
                                    "/redir" -> {
                                        out.write(
                                            ("HTTP/1.1 302 Found\r\n" +
                                                "Location: /final\r\n" +
                                                "Content-Length: 0\r\nConnection: close\r\n\r\n")
                                                .toByteArray(Charsets.US_ASCII)
                                        )
                                    }
                                    "/cross" -> {
                                        out.write(
                                            ("HTTP/1.1 302 Found\r\n" +
                                                "Location: http://127.0.0.1:$portB/checkAuth\r\n" +
                                                "Content-Length: 0\r\nConnection: close\r\n\r\n")
                                                .toByteArray(Charsets.US_ASCII)
                                        )
                                    }
                                    "/badScheme" -> {
                                        out.write(
                                            ("HTTP/1.1 302 Found\r\n" +
                                                "Location: file:///etc/passwd\r\n" +
                                                "Content-Length: 0\r\nConnection: close\r\n\r\n")
                                                .toByteArray(Charsets.US_ASCII)
                                        )
                                    }
                                    "/loop" -> {
                                        out.write(
                                            ("HTTP/1.1 302 Found\r\n" +
                                                "Location: /loop\r\n" +
                                                "Content-Length: 0\r\nConnection: close\r\n\r\n")
                                                .toByteArray(Charsets.US_ASCII)
                                        )
                                    }
                                    "/final" -> {
                                        val body = "arrived".toByteArray(Charsets.UTF_8)
                                        out.write(
                                            ("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n")
                                                .toByteArray(Charsets.US_ASCII)
                                        )
                                        out.write(body)
                                    }
                                    "/checkAuth" -> {
                                        val body = JSONObject().put("auth", authHeader).toString().toByteArray(Charsets.UTF_8)
                                        out.write(
                                            ("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n")
                                                .toByteArray(Charsets.US_ASCII)
                                        )
                                        out.write(body)
                                    }
                                }
                                out.flush()
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // Server closed
            }
        }

        val threadA = startRedirectServer(serverA)
        val threadB = startRedirectServer(serverB)
        try {
            val dispatcher = BridgeDispatcher(listOf(HttpBridgeModule()))
            val ctx = BridgeContext("test", "s1")

            // 1. followRedirects = false returns 302 directly
            val noFollow = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "r1",
                        "http.request",
                        JSONObject().put("url", "http://127.0.0.1:$portA/redir").put("followRedirects", false),
                    ),
                    ctx,
                )
            )
            assertTrue(noFollow.getBoolean("success"))
            assertEquals(302, noFollow.getJSONObject("result").getInt("status"))
            assertEquals("/final", noFollow.getJSONObject("result").getJSONObject("headers").getString("location"))

            // 2. followRedirects = true (default) follows valid redirect
            val followed = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "r2",
                        "http.request",
                        JSONObject().put("url", "http://127.0.0.1:$portA/redir"),
                    ),
                    ctx,
                )
            )
            assertTrue(followed.getBoolean("success"))
            assertEquals(200, followed.getJSONObject("result").getInt("status"))
            assertEquals("arrived", followed.getJSONObject("result").getString("body"))
            assertEquals("http://127.0.0.1:$portA/final", followed.getJSONObject("result").getString("url"))

            // 3. Cross-origin redirect strips Authorization header
            val crossOrigin = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "r3",
                        "http.request",
                        JSONObject()
                            .put("url", "http://127.0.0.1:$portA/cross")
                            .put("headers", JSONObject().put("Authorization", "Bearer secret-token")),
                    ),
                    ctx,
                )
            )
            assertTrue(crossOrigin.getBoolean("success"))
            assertEquals("", JSONObject(crossOrigin.getJSONObject("result").getString("body")).getString("auth"))

            // 4. Redirect to file:// is blocked with ACCESS_DENIED
            val badScheme = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "r4",
                        "http.request",
                        JSONObject().put("url", "http://127.0.0.1:$portA/badScheme"),
                    ),
                    ctx,
                )
            )
            assertFalse(badScheme.getBoolean("success"))
            assertEquals(BridgeErrorCode.ACCESS_DENIED.name, badScheme.getJSONObject("error").getString("code"))

            // 5. Redirect loop hits MAX_REDIRECTS and fails with NETWORK_ERROR
            val loopResp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "r5",
                        "http.request",
                        JSONObject().put("url", "http://127.0.0.1:$portA/loop"),
                    ),
                    ctx,
                )
            )
            assertFalse(loopResp.getBoolean("success"))
            assertEquals(BridgeErrorCode.NETWORK_ERROR.name, loopResp.getJSONObject("error").getString("code"))
        } finally {
            runCatching { serverA.close() }
            runCatching { serverB.close() }
            threadA.join(1000)
            threadB.join(1000)
        }
    }

    @Test
    fun httpRequest_supportsMultipartFormDataAndExplicitAbort() = runTest {
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val capturedContentType = AtomicReference("")
        val capturedBody = AtomicReference("")

        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    thread(isDaemon = true) {
                        runCatching {
                            socket.use { s ->
                                val input = s.getInputStream().bufferedReader(Charsets.UTF_8)
                                val reqLine = input.readLine() ?: return@use
                                val path = reqLine.split(" ").getOrElse(1) { "/" }
                                var contentLength = 0
                                var ct = ""
                                while (true) {
                                    val line = input.readLine() ?: break
                                    if (line.isEmpty()) break
                                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                                    } else if (line.startsWith("Content-Type:", ignoreCase = true)) {
                                        ct = line.substringAfter(":").trim()
                                    }
                                }
                                val bodyBuf = CharArray(contentLength)
                                var read = 0
                                while (read < contentLength) {
                                    val r = input.read(bodyBuf, read, contentLength - read)
                                    if (r < 0) break
                                    read += r
                                }
                                if (path == "/upload") {
                                    capturedContentType.set(ct)
                                    capturedBody.set(String(bodyBuf, 0, read))
                                    val reply = """{"uploaded":true}""".toByteArray(Charsets.UTF_8)
                                    val out = s.getOutputStream()
                                    out.write(
                                        ("HTTP/1.1 200 OK\r\nContent-Length: ${reply.size}\r\nConnection: close\r\n\r\n")
                                            .toByteArray(Charsets.US_ASCII)
                                    )
                                    out.write(reply)
                                    out.flush()
                                } else if (path == "/hang") {
                                    Thread.sleep(5000)
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // Server closed
            }
        }

        try {
            val module = HttpBridgeModule()
            val dispatcher = BridgeDispatcher(listOf(module))
            val ctx = BridgeContext("p1", "s1")

            val multipartParts = JSONArray()
                .put(JSONObject().put("name", "fieldA").put("value", "hello-droidx"))
                .put(
                    JSONObject()
                        .put("name", "fileB")
                        .put("filename", "sample.txt")
                        .put("contentType", "text/plain")
                        .put("base64", Base64.getEncoder().encodeToString("FILE_BYTES".toByteArray(Charsets.UTF_8)))
                )

            val uploadResp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "m1",
                        "http.request",
                        JSONObject()
                            .put("url", "http://127.0.0.1:$port/upload")
                            .put("method", "POST")
                            .put("multipart", multipartParts),
                    ),
                    ctx,
                )
            )
            assertTrue("Expected multipart upload to succeed: $uploadResp", uploadResp.getBoolean("success"))
            assertTrue(capturedContentType.get().startsWith("multipart/form-data; boundary=----DroidXBoundary"))
            assertTrue(capturedBody.get().contains("name=\"fieldA\""))
            assertTrue(capturedBody.get().contains("hello-droidx"))
            assertTrue(capturedBody.get().contains("name=\"fileB\"; filename=\"sample.txt\""))
            assertTrue(capturedBody.get().contains("FILE_BYTES"))

            // Explicit http.abort cancels in-flight /hang promptly
            val startMs = System.currentTimeMillis()
            val reqJob = async(Dispatchers.Default) {
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "m2",
                        "http.request",
                        JSONObject()
                            .put("url", "http://127.0.0.1:$port/hang")
                            .put("requestId", "abort-me-1")
                            .put("timeoutMs", 10_000),
                    ),
                    ctx,
                )
            }
            withContext(Dispatchers.Default) { delay(80) }
            val abortResp = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request("m3", "http.abort", JSONObject().put("requestId", "abort-me-1")),
                    ctx,
                )
            )
            assertTrue(abortResp.getJSONObject("result").getBoolean("aborted"))
            val rawAborted = JSONObject(reqJob.await())
            assertFalse(rawAborted.getBoolean("success"))
            assertEquals(BridgeErrorCode.CANCELLED.name, rawAborted.getJSONObject("error").getString("code"))
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue("Expected abort within 2500ms, took ${elapsedMs}ms", elapsedMs < 2500)
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun httpRequest_isolatesAbortRequestIdsAcrossSessions() = runTest {
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    thread(isDaemon = true) {
                        runCatching {
                            socket.use { s ->
                                val input = s.getInputStream().bufferedReader(Charsets.UTF_8)
                                val reqLine = input.readLine() ?: return@use
                                while (true) {
                                    val line = input.readLine() ?: break
                                    if (line.isEmpty()) break
                                }
                                if ("/slow" in reqLine) {
                                    Thread.sleep(300)
                                }
                                val reply = "ok".toByteArray(Charsets.UTF_8)
                                val out = s.getOutputStream()
                                out.write(("HTTP/1.1 200 OK\r\nContent-Length: ${reply.size}\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII))
                                out.write(reply)
                                out.flush()
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }

        val module = HttpBridgeModule()
        try {
            val dispatcher = BridgeDispatcher(listOf(module))
            val ctxA = BridgeContext("p1", "sess-A")
            val ctxB = BridgeContext("p2", "sess-B")

            val jobA = async(Dispatchers.Default) {
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "1",
                        "http.request",
                        JSONObject().put("url", "http://127.0.0.1:$port/slow").put("requestId", "httpreq-1"),
                    ),
                    ctxA,
                )
            }
            val jobB = async(Dispatchers.Default) {
                dispatcher.dispatch(
                    InboundBridgeMessage.Request(
                        "2",
                        "http.request",
                        JSONObject().put("url", "http://127.0.0.1:$port/slow").put("requestId", "httpreq-1"),
                    ),
                    ctxB,
                )
            }
            withContext(Dispatchers.Default) { delay(50) }
            // Aborting httpreq-1 in session A must NOT abort session B's httpreq-1
            val abortA = JSONObject(
                dispatcher.dispatch(
                    InboundBridgeMessage.Request("3", "http.abort", JSONObject().put("requestId", "httpreq-1")),
                    ctxA,
                )
            )
            assertTrue(abortA.getJSONObject("result").getBoolean("aborted"))
            val resA = JSONObject(jobA.await())
            val resB = JSONObject(jobB.await())
            assertFalse(resA.getBoolean("success"))
            assertEquals(BridgeErrorCode.CANCELLED.name, resA.getJSONObject("error").getString("code"))
            assertTrue("Expected session B request to succeed: $resB", resB.getBoolean("success"))
        } finally {
            module.shutdown()
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }
}
