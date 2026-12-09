package uz.droidxscript.bridge

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Bridge module exposing Android clipboard read/write under `droidx.clipboard.*`.
 * Note: on Android 10+ (API 29+), `getText()` returns `null` when the app lacks window focus.
 */
class ClipboardBridgeModule(
    context: Context,
    private val mainDispatcherProvider: () -> CoroutineDispatcher = { Dispatchers.Main.immediate },
) : BridgeModule {

    private val appContext = context.applicationContext

    override val namespace: String = "clipboard"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "clipboard.getText" to ::handleGetText,
        "clipboard.setText" to ::handleSetText,
    )

    private suspend fun handleGetText(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        if (context.isCancelled()) {
            throw BridgeException(BridgeErrorCode.CANCELLED, "Bridge session is closed")
        }
        val text = withContext(mainDispatcherProvider()) {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: throw BridgeException(BridgeErrorCode.UNSUPPORTED, "ClipboardManager is unavailable")
            val clip = cm.primaryClip
            if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0).coerceToText(appContext)?.toString()
            } else {
                null
            }
        }
        return JSONObject().put("text", text ?: JSONObject.NULL)
    }

    private suspend fun handleSetText(context: BridgeContext, args: JSONObject): JSONObject {
        if (context.isCancelled()) {
            throw BridgeException(BridgeErrorCode.CANCELLED, "Bridge session is closed")
        }
        val text = args.opt("text") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'text' must be a string")
        if (text.toByteArray(Charsets.UTF_8).size > MAX_CLIPBOARD_BYTES) {
            throw BridgeException(
                BridgeErrorCode.QUOTA_EXCEEDED,
                "Clipboard text exceeds maximum size ($MAX_CLIPBOARD_BYTES bytes)",
            )
        }
        val label = (args.opt("label") as? String)?.takeIf { it.isNotBlank() } ?: "DroidXScript"
        withContext(mainDispatcherProvider()) {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: throw BridgeException(BridgeErrorCode.UNSUPPORTED, "ClipboardManager is unavailable")
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
        }
        return JSONObject().put("ok", true)
    }

    companion object {
        const val MAX_CLIPBOARD_BYTES = 256 * 1024
    }
}
