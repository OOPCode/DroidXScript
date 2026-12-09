package uz.droidxscript.bridge

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import uz.droidxscript.platform.UiCoordinator
import uz.droidxscript.platform.UiCoordinatorException
import uz.droidxscript.platform.UiFailureKind

/**
 * Bridge module exposing script-driven UI notifications and dialogs under `droidx.ui.*`.
 */
class UiBridgeModule(
    private val uiCoordinator: UiCoordinator,
) : BridgeModule {

    override val namespace: String = "ui"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "ui.toast" to ::handleToast,
        "ui.alert" to ::handleAlert,
        "ui.confirm" to ::handleConfirm,
        "ui.prompt" to ::handlePrompt,
    )

    private suspend fun handleToast(context: BridgeContext, args: JSONObject): JSONObject {
        val message = args.opt("message") as? String
            ?: throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'message' must be a string")
        val long = (args.opt("long") as? Boolean) ?: false
        mapUiCall {
            uiCoordinator.toast(message = message, long = long, isCancelled = context.isCancelled)
        }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleAlert(context: BridgeContext, args: JSONObject): JSONObject {
        val title = (args.opt("title") as? String) ?: "Alert"
        val message = (args.opt("message") as? String) ?: ""
        mapUiCall {
            uiCoordinator.alert(
                sessionId = context.sessionId,
                title = title,
                message = message,
                isCancelled = context.isCancelled,
            )
        }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleConfirm(context: BridgeContext, args: JSONObject): JSONObject {
        val title = (args.opt("title") as? String) ?: "Confirm"
        val message = (args.opt("message") as? String) ?: ""
        val confirmed = mapUiCall {
            uiCoordinator.confirm(
                sessionId = context.sessionId,
                title = title,
                message = message,
                isCancelled = context.isCancelled,
            )
        }
        return JSONObject().put("confirmed", confirmed)
    }

    private suspend fun handlePrompt(context: BridgeContext, args: JSONObject): JSONObject {
        val title = (args.opt("title") as? String) ?: "Input"
        val message = (args.opt("message") as? String) ?: ""
        val defaultValue = (args.opt("defaultValue") as? String) ?: ""
        val value = mapUiCall {
            uiCoordinator.prompt(
                sessionId = context.sessionId,
                title = title,
                message = message,
                defaultValue = defaultValue,
                isCancelled = context.isCancelled,
            )
        }
        return JSONObject().put("value", value ?: JSONObject.NULL)
    }

    private inline fun <T> mapUiCall(block: () -> T): T {
        return try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: UiCoordinatorException) {
            val code = when (e.kind) {
                UiFailureKind.INVALID_ARGS -> BridgeErrorCode.INVALID_ARGS
                UiFailureKind.UNSUPPORTED -> BridgeErrorCode.UNSUPPORTED
                UiFailureKind.CANCELLED -> BridgeErrorCode.CANCELLED
            }
            throw BridgeException(code, e.message, e)
        }
    }
}
