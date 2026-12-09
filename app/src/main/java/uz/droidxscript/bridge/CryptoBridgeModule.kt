package uz.droidxscript.bridge

import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Bridge module exposing hashing, HMAC, secure random, UUID, and Base64 utilities under `droidx.crypto.*`.
 */
class CryptoBridgeModule : BridgeModule {

    private val secureRandom = SecureRandom()

    override val namespace: String = "crypto"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "crypto.sha256" to ::handleSha256,
        "crypto.hmacSha256" to ::handleHmacSha256,
        "crypto.randomUUID" to ::handleRandomUuid,
        "crypto.randomBytes" to ::handleRandomBytes,
        "crypto.base64Encode" to ::handleBase64Encode,
        "crypto.base64Decode" to ::handleBase64Decode,
    )

    private suspend fun handleSha256(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val input = args.opt("input") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'input' must be a string")
        val encoding = ((args.opt("encoding") as? String) ?: "utf8").lowercase()
        val inputBytes = decodeInputBytes(input, encoding)
        val digest = MessageDigest.getInstance("SHA-256").digest(inputBytes)
        return JSONObject().put("hex", toHex(digest))
    }

    private suspend fun handleHmacSha256(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val key = args.opt("key") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'key' must be a string")
        val input = args.opt("input") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'input' must be a string")
        if (key.isEmpty()) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "HMAC key must not be empty")
        }
        val encoding = ((args.opt("encoding") as? String) ?: "utf8").lowercase()
        val inputBytes = decodeInputBytes(input, encoding)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal(inputBytes)
        return JSONObject().put("hex", toHex(digest))
    }

    private suspend fun handleRandomUuid(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        return JSONObject().put("uuid", UUID.randomUUID().toString())
    }

    private suspend fun handleRandomBytes(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val rawLen = args.opt("length") as? Number
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'length' must be an integer")
        val asDouble = rawLen.toDouble()
        if (!asDouble.isFinite() || asDouble % 1.0 != 0.0 || asDouble < 1.0 || asDouble > MAX_RANDOM_BYTES.toDouble()) {
            throw BridgeException(
                BridgeErrorCode.INVALID_ARGS,
                "length must be an integer between 1 and $MAX_RANDOM_BYTES",
            )
        }
        val length = asDouble.toInt()
        val bytes = ByteArray(length)
        secureRandom.nextBytes(bytes)
        return JSONObject().put("base64", Base64.getEncoder().encodeToString(bytes))
    }

    private suspend fun handleBase64Encode(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val input = args.opt("input") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'input' must be a string")
        val encoded = Base64.getEncoder().encodeToString(input.toByteArray(Charsets.UTF_8))
        return JSONObject().put("base64", encoded)
    }

    private suspend fun handleBase64Decode(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val b64 = args.opt("base64") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'base64' must be a string")
        val bytes = try {
            Base64.getDecoder().decode(b64)
        } catch (e: IllegalArgumentException) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Invalid base64 string: ${e.message}", e)
        }
        return JSONObject().put("text", bytes.toString(Charsets.UTF_8))
    }

    private fun decodeInputBytes(input: String, encoding: String): ByteArray {
        return when (encoding) {
            "utf8", "utf-8" -> input.toByteArray(Charsets.UTF_8)
            "base64" -> try {
                Base64.getDecoder().decode(input)
            } catch (e: IllegalArgumentException) {
                throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Invalid base64 input: ${e.message}", e)
            }
            else -> throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Unsupported encoding '$encoding'")
        }
    }

    private fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xff
            sb.append(HEX_CHARS[v ushr 4])
            sb.append(HEX_CHARS[v and 0x0f])
        }
        return sb.toString()
    }

    companion object {
        const val MAX_RANDOM_BYTES = 4096
        private val HEX_CHARS = "0123456789abcdef".toCharArray()
    }
}
