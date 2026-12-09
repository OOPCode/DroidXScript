package uz.droidxscript.bridge

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import uz.droidxscript.platform.PermissionCoordinator
import uz.droidxscript.platform.PermissionCoordinatorException
import uz.droidxscript.platform.PermissionFailureKind

/**
 * Bridge module exposing Android permission inspection and runtime permission requests
 * under `droidx.permissions.*`.
 */
class PermissionBridgeModule(
    private val permissionCoordinator: PermissionCoordinator,
) : BridgeModule {

    override val namespace: String = "permissions"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "permissions.check" to ::handleCheck,
        "permissions.checkMultiple" to ::handleCheckMultiple,
        "permissions.request" to ::handleRequest,
        "permissions.requestMultiple" to ::handleRequestMultiple,
    )

    private suspend fun handleCheck(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val permission = requireNonBlankString(args, "permission")
        val granted = mapPermissionCall {
            permissionCoordinator.checkPermission(permission)
        }
        return JSONObject()
            .put("permission", permission)
            .put("granted", granted)
            .put("status", if (granted) "granted" else "denied")
    }

    private suspend fun handleCheckMultiple(
        @Suppress("UNUSED_PARAMETER") context: BridgeContext,
        args: JSONObject,
    ): JSONObject {
        val permissions = requirePermissionArray(args)
        val results = mapPermissionCall {
            permissionCoordinator.checkMultiple(permissions)
        }
        return JSONObject().put("results", resultsToJson(results))
    }

    private suspend fun handleRequest(context: BridgeContext, args: JSONObject): JSONObject {
        val permission = requireNonBlankString(args, "permission")
        val granted = mapPermissionCall {
            permissionCoordinator.requestPermission(
                permission = permission,
                isCancelled = context.isCancelled,
            )
        }
        return JSONObject()
            .put("permission", permission)
            .put("granted", granted)
            .put("status", if (granted) "granted" else "denied")
    }

    private suspend fun handleRequestMultiple(context: BridgeContext, args: JSONObject): JSONObject {
        val permissions = requirePermissionArray(args)
        val results = mapPermissionCall {
            permissionCoordinator.requestMultiple(
                permissions = permissions,
                isCancelled = context.isCancelled,
            )
        }
        return JSONObject().put("results", resultsToJson(results))
    }

    private fun requireNonBlankString(args: JSONObject, key: String): String {
        val value = args.opt(key) as? String
        if (value.isNullOrBlank()) {
            throw BridgeException(
                BridgeErrorCode.INVALID_ARGS,
                "Argument '$key' must be a non-blank string",
            )
        }
        return value
    }

    private fun requirePermissionArray(args: JSONObject): List<String> {
        val arr = args.opt("permissions") as? JSONArray
            ?: throw BridgeException(
                BridgeErrorCode.INVALID_ARGS,
                "Argument 'permissions' must be an array of strings",
            )
        val list = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.opt(i) as? String
            if (item.isNullOrBlank()) {
                throw BridgeException(
                    BridgeErrorCode.INVALID_ARGS,
                    "Permission at index $i must be a non-blank string",
                )
            }
            list.add(item)
        }
        return list
    }

    private fun resultsToJson(results: Map<String, Boolean>): JSONObject {
        val obj = JSONObject()
        for ((k, v) in results) {
            obj.put(k, v)
        }
        return obj
    }

    private inline fun <T> mapPermissionCall(block: () -> T): T {
        return try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (pce: PermissionCoordinatorException) {
            val code = when (pce.kind) {
                PermissionFailureKind.INVALID_ARGS -> BridgeErrorCode.INVALID_ARGS
                PermissionFailureKind.UNSUPPORTED -> BridgeErrorCode.UNSUPPORTED
                PermissionFailureKind.CANCELLED -> BridgeErrorCode.CANCELLED
            }
            throw BridgeException(code, pce.message, pce)
        }
    }
}
