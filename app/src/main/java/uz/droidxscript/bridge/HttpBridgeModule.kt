package uz.droidxscript.bridge

import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Bridge module exposing HTTP/HTTPS networking under `droidx.http.*` using `HttpURLConnection`.
 */
class HttpBridgeModule(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    val maxRequestBytes: Int = DEFAULT_MAX_BODY_BYTES,
    val maxResponseBytes: Int = DEFAULT_MAX_BODY_BYTES,
) : BridgeModule {

    private data class InFlightRequest(
        val sessionId: String,
        val cancelled: AtomicBoolean,
        val connectionRef: AtomicReference<HttpURLConnection?>,
    )

    private val ioScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val inFlightRequests = ConcurrentHashMap<String, InFlightRequest>()

    override val namespace: String = "http"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "http.request" to ::handleRequest,
        "http.abort" to ::handleAbort,
    )

    private fun inFlightKey(sessionId: String, requestId: String): String = "$sessionId::$requestId"

    fun releaseSession(sessionId: String) {
        val toAbort = inFlightRequests.entries.filter { it.value.sessionId == sessionId }
        for ((key, entry) in toAbort) {
            if (inFlightRequests.remove(key, entry)) {
                entry.cancelled.set(true)
                ioScope.launch {
                    runCatching { entry.connectionRef.get()?.disconnect() }
                }
            }
        }
    }

    fun shutdown() {
        val all = inFlightRequests.entries.toList()
        for ((key, entry) in all) {
            if (inFlightRequests.remove(key, entry)) {
                entry.cancelled.set(true)
                runCatching { entry.connectionRef.get()?.disconnect() }
            }
        }
        ioScope.cancel()
    }

    private suspend fun handleAbort(context: BridgeContext, args: JSONObject): JSONObject {
        val requestId = (args.opt("requestId") as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'requestId' must be a non-empty string")
        val key = inFlightKey(context.sessionId, requestId)
        val entry = inFlightRequests[key]
        if (entry == null || entry.sessionId != context.sessionId) {
            return JSONObject().put("aborted", false)
        }
        entry.cancelled.set(true)
        inFlightRequests.remove(key, entry)
        ioScope.launch {
            runCatching { entry.connectionRef.get()?.disconnect() }
        }
        return JSONObject().put("aborted", true)
    }

    private suspend fun handleRequest(context: BridgeContext, args: JSONObject): JSONObject {
        val urlString = (args.opt("url") as? String)?.trim()
        if (urlString.isNullOrEmpty()) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'url' must be a non-empty string")
        }
        val uri = try {
            URI(urlString)
        } catch (e: Exception) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Invalid URL: ${e.message}", e)
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            throw BridgeException(
                BridgeErrorCode.INVALID_ARGS,
                "Only http:// and https:// URLs are supported (got '$scheme')",
            )
        }

        val method = ((args.opt("method") as? String) ?: "GET").trim().uppercase()
        if (method !in ALLOWED_METHODS) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Unsupported HTTP method: $method")
        }

        val timeoutMs = parseTimeoutMs(args)
        val followRedirects = if (args.has("followRedirects") && args.get("followRedirects") != JSONObject.NULL) {
            args.get("followRedirects") as? Boolean
                ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'followRedirects' must be a boolean")
        } else {
            true
        }

        val responseType = ((args.opt("responseType") as? String) ?: "text").trim().lowercase()
        if (responseType !in ALLOWED_RESPONSE_TYPES) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Unsupported responseType: $responseType")
        }

        val headers = parseHeaders(args).toMutableMap()
        val requestBytes = parseRequestBody(args, headers)
        if (requestBytes != null && (method == "GET" || method == "HEAD")) {
            throw BridgeException(
                BridgeErrorCode.INVALID_ARGS,
                "HTTP $method requests cannot include a request body",
            )
        }

        val requestId = (args.opt("requestId") as? String)?.trim()?.takeIf { it.isNotEmpty() }

        return suspendCancellableCoroutine { cont ->
            if (context.isCancelled()) {
                cont.resumeWithException(BridgeException(BridgeErrorCode.CANCELLED, "HTTP request cancelled"))
                return@suspendCancellableCoroutine
            }

            val cancelled = AtomicBoolean(false)
            val activeConnection = AtomicReference<HttpURLConnection?>(null)
            val trackingKey = requestId?.let { inFlightKey(context.sessionId, it) }
            val trackedEntry = trackingKey?.let { key ->
                InFlightRequest(context.sessionId, cancelled, activeConnection).also {
                    inFlightRequests[key] = it
                }
            }

            cont.invokeOnCancellation {
                cancelled.set(true)
                if (trackingKey != null && trackedEntry != null) {
                    inFlightRequests.remove(trackingKey, trackedEntry)
                }
                // Disconnect asynchronously because HttpURLConnection.disconnect() is synchronized
                // and would block the cancelling thread if getResponseCode() holds the monitor.
                ioScope.launch {
                    runCatching { activeConnection.get()?.disconnect() }
                }
            }

            ioScope.launch {
                var connection: HttpURLConnection? = null
                try {
                    val initialWasLocal = isLocalAddressHost(uri.host)
                    var currentUri = uri
                    var currentMethod = method
                    var currentHeaders = headers.toMutableMap()
                    var currentBody = requestBytes
                    var redirectCount = 0

                    while (true) {
                        if (cancelled.get() || context.isCancelled()) {
                            if (cont.isActive) {
                                cont.resumeWithException(BridgeException(BridgeErrorCode.CANCELLED, "HTTP request cancelled"))
                            }
                            return@launch
                        }

                        val conn = (currentUri.toURL().openConnection() as HttpURLConnection).apply {
                            requestMethod = currentMethod
                            connectTimeout = timeoutMs
                            readTimeout = timeoutMs
                            // Always keep automatic redirects off; follow manually with strict validation below.
                            instanceFollowRedirects = false
                            useCaches = false
                            for ((k, v) in currentHeaders) {
                                setRequestProperty(k, v)
                            }
                            if (currentBody != null) {
                                doOutput = true
                                setFixedLengthStreamingMode(currentBody.size)
                            }
                        }
                        connection = conn
                        activeConnection.set(conn)

                        if (cancelled.get() || context.isCancelled()) {
                            runCatching { conn.disconnect() }
                            if (cont.isActive) {
                                cont.resumeWithException(BridgeException(BridgeErrorCode.CANCELLED, "HTTP request cancelled"))
                            }
                            return@launch
                        }

                        if (currentBody != null) {
                            conn.outputStream.use { os ->
                                os.write(currentBody)
                                os.flush()
                            }
                        }

                        if (cancelled.get() || context.isCancelled()) {
                            if (cont.isActive) {
                                cont.resumeWithException(BridgeException(BridgeErrorCode.CANCELLED, "HTTP request cancelled"))
                            }
                            return@launch
                        }

                        val status = conn.responseCode
                        val location = conn.getHeaderField("Location")?.trim()

                        if (followRedirects && status in REDIRECT_STATUS_CODES && !location.isNullOrEmpty()) {
                            if (redirectCount >= MAX_REDIRECTS) {
                                throw BridgeException(
                                    BridgeErrorCode.NETWORK_ERROR,
                                    "Too many HTTP redirects (max $MAX_REDIRECTS)",
                                )
                            }
                            val nextUri = resolveAndValidateRedirectUri(
                                currentUri = currentUri,
                                location = location,
                                allowLocalTarget = initialWasLocal,
                            )
                            val sameOrigin = isSameOrigin(currentUri, nextUri)
                            if (!sameOrigin) {
                                stripSensitiveHeaders(currentHeaders)
                            }
                            if (status == 303 || ((status == 301 || status == 302) && currentMethod == "POST")) {
                                currentMethod = "GET"
                                currentBody = null
                                removeContentHeaders(currentHeaders)
                            }
                            activeConnection.compareAndSet(conn, null)
                            runCatching { conn.disconnect() }
                            connection = null
                            currentUri = nextUri
                            redirectCount++
                            continue
                        }

                        val statusText = conn.responseMessage ?: ""
                        val finalUrl = conn.url?.toString() ?: currentUri.toString()

                        val respHeaders = JSONObject()
                        for ((key, values) in conn.headerFields) {
                            if (key != null && !values.isNullOrEmpty()) {
                                respHeaders.put(key.lowercase(), values.joinToString(", "))
                            }
                        }

                        val stream = if (status >= 400) {
                            conn.errorStream
                        } else {
                            conn.inputStream
                        }

                        val bodyBytes = if (currentMethod == "HEAD" || stream == null) {
                            ByteArray(0)
                        } else {
                            stream.use { input ->
                                readBounded(input, maxResponseBytes) { cancelled.get() || context.isCancelled() }
                            }
                        }

                        val out = JSONObject()
                            .put("status", status)
                            .put("statusText", statusText)
                            .put("ok", status in 200..299)
                            .put("url", finalUrl)
                            .put("headers", respHeaders)

                        if (responseType == "base64") {
                            out.put("bodyBase64", Base64.getEncoder().encodeToString(bodyBytes))
                        } else {
                            out.put("body", bodyBytes.toString(Charsets.UTF_8))
                        }

                        if (cont.isActive) {
                            cont.resume(out)
                        }
                        return@launch
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    if (cont.isActive) {
                        cont.resumeWithException(ce)
                    }
                } catch (be: BridgeException) {
                    if (cont.isActive) {
                        cont.resumeWithException(be)
                    }
                } catch (ste: SocketTimeoutException) {
                    if (cont.isActive) {
                        val err = if (cancelled.get() || context.isCancelled()) {
                            BridgeException(BridgeErrorCode.CANCELLED, "HTTP request cancelled", ste)
                        } else {
                            BridgeException(BridgeErrorCode.TIMEOUT, "HTTP request timed out: ${ste.message}", ste)
                        }
                        cont.resumeWithException(err)
                    }
                } catch (se: SecurityException) {
                    if (cont.isActive) {
                        cont.resumeWithException(
                            BridgeException(BridgeErrorCode.PERMISSION_DENIED, "HTTP permission denied: ${se.message}", se)
                        )
                    }
                } catch (ioe: IOException) {
                    if (cont.isActive) {
                        val err = if (cancelled.get() || context.isCancelled()) {
                            BridgeException(BridgeErrorCode.CANCELLED, "HTTP request cancelled", ioe)
                        } else {
                            BridgeException(BridgeErrorCode.NETWORK_ERROR, "HTTP network error: ${ioe.message}", ioe)
                        }
                        cont.resumeWithException(err)
                    }
                } catch (t: Throwable) {
                    if (cont.isActive) {
                        cont.resumeWithException(t)
                    }
                } finally {
                    if (trackingKey != null && trackedEntry != null) {
                        inFlightRequests.remove(trackingKey, trackedEntry)
                    }
                    activeConnection.compareAndSet(connection, null)
                    runCatching { connection?.disconnect() }
                }
            }
        }
    }

    private fun readBounded(
        input: java.io.InputStream,
        limit: Int,
        isCancelled: () -> Boolean,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            if (isCancelled()) {
                throw BridgeException(BridgeErrorCode.CANCELLED, "HTTP request cancelled")
            }
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) {
                throw BridgeException(
                    BridgeErrorCode.RESOURCE_LIMIT_EXCEEDED,
                    "HTTP response body exceeds maximum size ($limit bytes)",
                )
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun parseTimeoutMs(args: JSONObject): Int {
        if (!args.has("timeoutMs") || args.get("timeoutMs") == JSONObject.NULL) {
            return DEFAULT_TIMEOUT_MS
        }
        val num = args.get("timeoutMs") as? Number
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'timeoutMs' must be a number")
        val value = num.toInt()
        if (value !in MIN_TIMEOUT_MS..MAX_TIMEOUT_MS) {
            throw BridgeException(
                BridgeErrorCode.INVALID_ARGS,
                "timeoutMs must be between $MIN_TIMEOUT_MS and $MAX_TIMEOUT_MS",
            )
        }
        return value
    }

    private fun parseHeaders(args: JSONObject): Map<String, String> {
        if (!args.has("headers") || args.get("headers") == JSONObject.NULL) {
            return emptyMap()
        }
        val obj = args.get("headers") as? JSONObject
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'headers' must be an object")
        val map = LinkedHashMap<String, String>(obj.length())
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.isBlank() || '\r' in k || '\n' in k) {
                throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Invalid HTTP header name")
            }
            val v = obj.opt(k)
            if (v != null && v != JSONObject.NULL) {
                val strVal = v.toString()
                if ('\r' in strVal || '\n' in strVal) {
                    throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Invalid HTTP header value for '$k'")
                }
                map[k] = strVal
            }
        }
        return map
    }

    private fun parseRequestBody(args: JSONObject, headers: MutableMap<String, String>): ByteArray? {
        if (args.has("multipart") && args.get("multipart") != JSONObject.NULL) {
            val parts = args.get("multipart") as? JSONArray
                ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'multipart' must be an array")
            return buildMultipartBody(parts, headers)
        }
        if (args.has("bodyBase64") && args.get("bodyBase64") != JSONObject.NULL) {
            val b64 = args.get("bodyBase64") as? String
                ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'bodyBase64' must be a string")
            val bytes = try {
                Base64.getDecoder().decode(b64)
            } catch (e: IllegalArgumentException) {
                throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Invalid bodyBase64 string: ${e.message}", e)
            }
            if (bytes.size > maxRequestBytes) {
                throw BridgeException(
                    BridgeErrorCode.QUOTA_EXCEEDED,
                    "Request body size (${bytes.size} bytes) exceeds limit ($maxRequestBytes bytes)",
                )
            }
            return bytes
        }
        if (args.has("body") && args.get("body") != JSONObject.NULL) {
            val raw = args.get("body") as? String
                ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'body' must be a string")
            val bytes = raw.toByteArray(Charsets.UTF_8)
            if (bytes.size > maxRequestBytes) {
                throw BridgeException(
                    BridgeErrorCode.QUOTA_EXCEEDED,
                    "Request body size (${bytes.size} bytes) exceeds limit ($maxRequestBytes bytes)",
                )
            }
            return bytes
        }
        return null
    }

    private fun buildMultipartBody(parts: JSONArray, headers: MutableMap<String, String>): ByteArray {
        val boundary = "----DroidXBoundary${UUID.randomUUID().toString().replace("-", "")}"
        val out = ByteArrayOutputStream()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i)
                ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Multipart item at index $i must be an object")
            val name = (part.opt("name") as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Multipart part at index $i missing 'name'")
            if ('"' in name || '\r' in name || '\n' in name) {
                throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Invalid multipart field name")
            }
            val filename = (part.opt("filename") as? String)?.replace("\"", "_")?.replace("\r", "")?.replace("\n", "")
            val contentType = (part.opt("contentType") as? String)?.replace("\r", "")?.replace("\n", "")
            val payloadBytes = when {
                part.has("base64") && part.get("base64") != JSONObject.NULL -> {
                    val b64 = part.get("base64") as? String
                        ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Multipart 'base64' must be a string")
                    try {
                        Base64.getDecoder().decode(b64)
                    } catch (e: IllegalArgumentException) {
                        throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Invalid multipart base64: ${e.message}", e)
                    }
                }
                part.has("value") && part.get("value") != JSONObject.NULL -> {
                    part.get("value").toString().toByteArray(Charsets.UTF_8)
                }
                else -> ByteArray(0)
            }

            val headerPart = buildString {
                append("--").append(boundary).append("\r\n")
                append("Content-Disposition: form-data; name=\"").append(name).append("\"")
                if (!filename.isNullOrBlank()) {
                    append("; filename=\"").append(filename).append("\"")
                }
                append("\r\n")
                if (!contentType.isNullOrBlank()) {
                    append("Content-Type: ").append(contentType).append("\r\n")
                } else if (!filename.isNullOrBlank()) {
                    append("Content-Type: application/octet-stream\r\n")
                }
                append("\r\n")
            }
            out.write(headerPart.toByteArray(Charsets.UTF_8))
            out.write(payloadBytes)
            out.write("\r\n".toByteArray(Charsets.UTF_8))
            if (out.size() > maxRequestBytes) {
                throw BridgeException(
                    BridgeErrorCode.QUOTA_EXCEEDED,
                    "Multipart request body exceeds limit ($maxRequestBytes bytes)",
                )
            }
        }
        out.write("--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        val finalBytes = out.toByteArray()
        if (finalBytes.size > maxRequestBytes) {
            throw BridgeException(
                BridgeErrorCode.QUOTA_EXCEEDED,
                "Multipart request body (${finalBytes.size} bytes) exceeds limit ($maxRequestBytes bytes)",
            )
        }
        val staleKeys = headers.keys.filter { it.equals("content-type", ignoreCase = true) }
        for (k in staleKeys) headers.remove(k)
        headers["Content-Type"] = "multipart/form-data; boundary=$boundary"
        return finalBytes
    }

    private fun resolveAndValidateRedirectUri(
        currentUri: URI,
        location: String,
        allowLocalTarget: Boolean,
    ): URI {
        val nextUri = try {
            currentUri.resolve(location)
        } catch (e: Exception) {
            throw BridgeException(BridgeErrorCode.NETWORK_ERROR, "Invalid redirect Location '$location': ${e.message}", e)
        }
        val nextScheme = nextUri.scheme?.lowercase()
        if (nextScheme != "http" && nextScheme != "https") {
            throw BridgeException(
                BridgeErrorCode.ACCESS_DENIED,
                "Redirect to unsupported scheme '$nextScheme' is blocked",
            )
        }
        if (currentUri.scheme.equals("https", ignoreCase = true) && nextScheme == "http") {
            throw BridgeException(
                BridgeErrorCode.ACCESS_DENIED,
                "HTTPS to HTTP redirect downgrade is blocked",
            )
        }
        if (!allowLocalTarget && isLocalAddressHost(nextUri.host)) {
            throw BridgeException(
                BridgeErrorCode.ACCESS_DENIED,
                "Redirect to local/loopback host '${nextUri.host}' is blocked",
            )
        }
        return nextUri
    }

    private fun isSameOrigin(a: URI, b: URI): Boolean {
        val schemeA = a.scheme?.lowercase() ?: ""
        val schemeB = b.scheme?.lowercase() ?: ""
        val hostA = a.host?.lowercase() ?: ""
        val hostB = b.host?.lowercase() ?: ""
        return schemeA == schemeB && hostA == hostB && effectivePort(a) == effectivePort(b)
    }

    private fun effectivePort(uri: URI): Int {
        if (uri.port != -1) return uri.port
        return if (uri.scheme.equals("https", ignoreCase = true)) 443 else 80
    }

    private fun isLocalAddressHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val normalized = host.trim().lowercase().removeSurrounding("[", "]")
        if (normalized == "localhost" || normalized.endsWith(".localhost")) return true
        return runCatching {
            val addrs = InetAddress.getAllByName(normalized)
            addrs.any { it.isLoopbackAddress || it.isAnyLocalAddress || it.isLinkLocalAddress }
        }.getOrDefault(false)
    }

    private fun stripSensitiveHeaders(headers: MutableMap<String, String>) {
        val toRemove = headers.keys.filter { it.lowercase() in SENSITIVE_REDIRECT_HEADERS }
        for (key in toRemove) {
            headers.remove(key)
        }
    }

    private fun removeContentHeaders(headers: MutableMap<String, String>) {
        val toRemove = headers.keys.filter {
            val lower = it.lowercase()
            lower == "content-type" || lower == "content-length" || lower == "content-encoding"
        }
        for (key in toRemove) {
            headers.remove(key)
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 15_000
        const val MIN_TIMEOUT_MS = 100
        const val MAX_TIMEOUT_MS = 60_000
        const val DEFAULT_MAX_BODY_BYTES = 512 * 1024
        const val MAX_REDIRECTS = 5

        private val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)
        private val SENSITIVE_REDIRECT_HEADERS = setOf("authorization", "proxy-authorization", "cookie")
        private val ALLOWED_METHODS = setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS")
        private val ALLOWED_RESPONSE_TYPES = setOf("text", "json", "base64")
    }
}
