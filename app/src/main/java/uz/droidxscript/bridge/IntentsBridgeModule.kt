package uz.droidxscript.bridge

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import uz.droidxscript.platform.LaunchIntentStore
import uz.droidxscript.runtime.ProjectRuntimeManager
import java.net.URI

interface IntentGateway {
    fun openUrl(url: String)
    fun shareText(text: String, title: String?)
    fun launchApp(packageName: String): Boolean
    fun sendBroadcast(action: String, extras: Map<String, Any?>, targetPackage: String?)
}

class AndroidIntentGateway(
    context: Context,
) : IntentGateway {

    private val appContext = context.applicationContext

    override fun openUrl(url: String) {
        val parsed = try {
            URI(url)
        } catch (e: Exception) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Invalid URL: ${e.message}", e)
        }
        val scheme = parsed.scheme?.lowercase()
        if (scheme.isNullOrBlank() || scheme in BLOCKED_URI_SCHEMES) {
            throw BridgeException(BridgeErrorCode.ACCESS_DENIED, "URI scheme '$scheme' is not allowed")
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            appContext.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            throw BridgeException(BridgeErrorCode.UNSUPPORTED, "No app installed to handle URL scheme '$scheme'", e)
        }
    }

    override fun shareText(text: String, title: String?) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (!title.isNullOrBlank()) {
                putExtra(Intent.EXTRA_SUBJECT, title)
            }
        }
        val chooser = Intent.createChooser(shareIntent, title?.takeIf { it.isNotBlank() } ?: "Share").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        appContext.startActivity(chooser)
    }

    override fun launchApp(packageName: String): Boolean {
        val launch = appContext.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(launch)
        return true
    }

    override fun sendBroadcast(action: String, extras: Map<String, Any?>, targetPackage: String?) {
        val intent = Intent(action)
        if (!targetPackage.isNullOrBlank()) {
            intent.setPackage(targetPackage)
        }
        for ((k, v) in extras) {
            when (v) {
                is Boolean -> intent.putExtra(k, v)
                is Int -> intent.putExtra(k, v)
                is Long -> intent.putExtra(k, v)
                is Double -> intent.putExtra(k, v)
                is Float -> intent.putExtra(k, v)
                is String -> intent.putExtra(k, v)
                null -> Unit
                else -> intent.putExtra(k, v.toString())
            }
        }
        try {
            appContext.sendBroadcast(intent)
        } catch (se: SecurityException) {
            throw BridgeException(BridgeErrorCode.PERMISSION_DENIED, "Broadcast denied by OS: ${se.message}", se)
        }
    }

    companion object {
        private val BLOCKED_URI_SCHEMES = setOf("file", "javascript", "data")
    }
}

/**
 * Exposes safe Android Intent helpers and inbound Share/Shortcut payloads via `droidx.intents.*`.
 */
class IntentsBridgeModule(
    private val launchIntentStore: LaunchIntentStore,
    private val gateway: IntentGateway,
) : BridgeModule {

    override val namespace: String = "intents"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "intents.getLastIntent" to ::handleGetLastIntent,
        "intents.openUrl" to ::handleOpenUrl,
        "intents.shareText" to ::handleShareText,
        "intents.launchApp" to ::handleLaunchApp,
        "intents.sendBroadcast" to ::handleSendBroadcast,
    )

    private suspend fun handleGetLastIntent(
        context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val consume = args.optBoolean("consume", false)
        val peeked = launchIntentStore.peek()
        if (peeked != null &&
            peeked.projectId != null &&
            context.scriptId != peeked.projectId &&
            context.scriptId != ProjectRuntimeManager.REPL_OWNER_ID
        ) {
            return JSONObject()
                .put("hasIntent", false)
                .put("intent", JSONObject.NULL)
        }
        val payload = if (consume) launchIntentStore.consume() else peeked
        return JSONObject()
            .put("hasIntent", payload != null)
            .put("intent", payload?.toJson() ?: JSONObject.NULL)
    }

    private suspend fun handleOpenUrl(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val url = (args.opt("url") as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'url' must be a non-empty string")
        gateway.openUrl(url)
        return JSONObject().put("opened", true)
    }

    private suspend fun handleShareText(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val text = (args.opt("text") as? String)
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'text' must be a string")
        val title = (args.opt("title") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        gateway.shareText(text = text.take(MAX_SHARE_CHARS), title = title)
        return JSONObject().put("shared", true)
    }

    private suspend fun handleLaunchApp(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val pkg = (args.opt("packageName") as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'packageName' must be a non-empty string")
        val launched = gateway.launchApp(pkg)
        return JSONObject().put("launched", launched)
    }

    private suspend fun handleSendBroadcast(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val action = (args.opt("action") as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'action' must be a non-empty string")
        val targetPackage = (args.opt("packageName") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val extrasObj = args.opt("extras") as? JSONObject
        val extras = LinkedHashMap<String, Any?>()
        if (extrasObj != null) {
            val keys = extrasObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = extrasObj.opt(k)
                if (v != JSONObject.NULL) {
                    extras[k] = v
                }
            }
        }
        gateway.sendBroadcast(action = action, extras = extras, targetPackage = targetPackage)
        return JSONObject().put("sent", true)
    }

    companion object {
        private const val MAX_SHARE_CHARS = 256 * 1024
    }
}
