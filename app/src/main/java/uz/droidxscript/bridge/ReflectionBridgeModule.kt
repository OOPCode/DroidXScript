package uz.droidxscript.bridge

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import uz.droidxscript.reflection.ReflectionErrorCode
import uz.droidxscript.reflection.ReflectionException
import uz.droidxscript.reflection.ReflectionRequestContext
import uz.droidxscript.reflection.ReflectionRuntime

/**
 * Thin bridge adapter connecting `uz.droidxscript.bridge` to the decoupled
 * [ReflectionRuntime] subsystem under the `android.*` namespace.
 */
class ReflectionBridgeModule(
    private val reflectionRuntime: ReflectionRuntime,
) : BridgeModule {

    override val namespace: String = "android"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "android.getContext" to ::handleGetContext,
        "android.getSystemService" to ::handleGetSystemService,
        "android.newInstance" to ::handleNewInstance,
        "android.invokeStatic" to ::handleInvokeStatic,
        "android.invoke" to ::handleInvoke,
        "android.getStaticField" to ::handleGetStaticField,
        "android.getField" to ::handleGetField,
        "android.release" to ::handleRelease,
        "android.releaseAll" to ::handleReleaseAll,
        "android.describe" to ::handleDescribe,
    )

    private suspend fun handleGetContext(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val descriptor = mapReflectionCall {
            reflectionRuntime.getContext(context.toReflectionContext())
        }
        return descriptor.toJson()
    }

    private suspend fun handleGetSystemService(context: BridgeContext, args: JSONObject): JSONObject {
        val name = requireNonBlankString(args, "name")
        val mainThread = optionalBoolean(args, "mainThread")
        val descriptor = mapReflectionCall {
            reflectionRuntime.getSystemService(
                requestContext = context.toReflectionContext(),
                serviceName = name,
                mainThread = mainThread,
            )
        }
        return descriptor.toJson()
    }

    private suspend fun handleNewInstance(context: BridgeContext, args: JSONObject): JSONObject {
        val className = requireNonBlankString(args, "className")
        val callArgs = optionalArgsArray(args)
        val mainThread = optionalBoolean(args, "mainThread")
        val descriptor = mapReflectionCall {
            reflectionRuntime.newInstance(
                requestContext = context.toReflectionContext(),
                className = className,
                args = callArgs,
                mainThread = mainThread,
            )
        }
        return descriptor.toJson()
    }

    private suspend fun handleInvokeStatic(context: BridgeContext, args: JSONObject): JSONObject {
        val className = requireNonBlankString(args, "className")
        val method = requireNonBlankString(args, "method")
        val callArgs = optionalArgsArray(args)
        val mainThread = optionalBoolean(args, "mainThread")
        val value = mapReflectionCall {
            reflectionRuntime.invokeStatic(
                requestContext = context.toReflectionContext(),
                className = className,
                methodName = method,
                args = callArgs,
                mainThread = mainThread,
            )
        }
        return JSONObject().put("value", value)
    }

    private suspend fun handleInvoke(context: BridgeContext, args: JSONObject): JSONObject {
        val handle = requireNonBlankString(args, "handle")
        val method = requireNonBlankString(args, "method")
        val callArgs = optionalArgsArray(args)
        val mainThread = optionalBoolean(args, "mainThread")
        val value = mapReflectionCall {
            reflectionRuntime.invoke(
                requestContext = context.toReflectionContext(),
                handleId = handle,
                methodName = method,
                args = callArgs,
                mainThread = mainThread,
            )
        }
        return JSONObject().put("value", value)
    }

    private suspend fun handleGetStaticField(context: BridgeContext, args: JSONObject): JSONObject {
        val className = requireNonBlankString(args, "className")
        val field = requireNonBlankString(args, "field")
        val value = mapReflectionCall {
            reflectionRuntime.getStaticField(
                requestContext = context.toReflectionContext(),
                className = className,
                fieldName = field,
            )
        }
        return JSONObject().put("value", value)
    }

    private suspend fun handleGetField(context: BridgeContext, args: JSONObject): JSONObject {
        val handle = requireNonBlankString(args, "handle")
        val field = requireNonBlankString(args, "field")
        val value = mapReflectionCall {
            reflectionRuntime.getField(
                requestContext = context.toReflectionContext(),
                handleId = handle,
                fieldName = field,
            )
        }
        return JSONObject().put("value", value)
    }

    private suspend fun handleRelease(context: BridgeContext, args: JSONObject): JSONObject {
        val handle = requireNonBlankString(args, "handle")
        val released = mapReflectionCall {
            reflectionRuntime.releaseHandle(context.toReflectionContext(), handle)
        }
        return JSONObject().put("released", released)
    }

    private suspend fun handleReleaseAll(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val releasedCount = mapReflectionCall {
            reflectionRuntime.releaseAllHandles(context.toReflectionContext())
        }
        return JSONObject().put("releasedCount", releasedCount)
    }

    private suspend fun handleDescribe(context: BridgeContext, args: JSONObject): JSONObject {
        val rawHandle = args.opt("handle")
        val rawClassName = args.opt("className")
        val desc = mapReflectionCall {
            when {
                rawHandle != null && rawHandle != JSONObject.NULL -> {
                    val handle = rawHandle as? String
                    if (handle.isNullOrBlank()) {
                        throw BridgeException(
                            BridgeErrorCode.INVALID_ARGS,
                            "Argument 'handle' must be a non-blank string",
                        )
                    }
                    reflectionRuntime.describeHandle(context.toReflectionContext(), handle)
                }
                rawClassName != null && rawClassName != JSONObject.NULL -> {
                    val className = rawClassName as? String
                    if (className.isNullOrBlank()) {
                        throw BridgeException(
                            BridgeErrorCode.INVALID_ARGS,
                            "Argument 'className' must be a non-blank string",
                        )
                    }
                    reflectionRuntime.describeClass(className)
                }
                else -> {
                    throw BridgeException(
                        BridgeErrorCode.INVALID_ARGS,
                        "Argument 'handle' is required",
                    )
                }
            }
        }
        val out = JSONObject()
            .put("className", desc.className)
            .put("methods", JSONArray(desc.methods))
            .put("fields", JSONArray(desc.fields))
        if (desc.handleId != null) {
            out.put("handle", desc.handleId)
        }
        return out
    }

    private fun BridgeContext.toReflectionContext(): ReflectionRequestContext {
        return ReflectionRequestContext(
            sessionId = sessionId,
            scriptId = scriptId,
            isCancelled = isCancelled,
        )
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

    private fun optionalArgsArray(args: JSONObject): JSONArray {
        if (!args.has("args")) return JSONArray()
        val raw = args.get("args")
        if (raw == JSONObject.NULL) return JSONArray()
        return raw as? JSONArray ?: throw BridgeException(
            BridgeErrorCode.INVALID_ARGS,
            "Argument 'args' must be an array",
        )
    }

    private fun optionalBoolean(args: JSONObject, key: String): Boolean {
        if (!args.has(key)) return false
        val raw = args.get(key)
        if (raw == JSONObject.NULL) return false
        return raw as? Boolean ?: throw BridgeException(
            BridgeErrorCode.INVALID_ARGS,
            "Argument '$key' must be a boolean",
        )
    }

    private inline fun <T> mapReflectionCall(block: () -> T): T {
        return try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (be: BridgeException) {
            throw be
        } catch (re: ReflectionException) {
            throw BridgeException(re.code.toBridgeErrorCode(), re.message, re)
        }
    }

    private fun ReflectionErrorCode.toBridgeErrorCode(): BridgeErrorCode = when (this) {
        ReflectionErrorCode.ACCESS_DENIED -> BridgeErrorCode.ACCESS_DENIED
        ReflectionErrorCode.PERMISSION_DENIED -> BridgeErrorCode.PERMISSION_DENIED
        ReflectionErrorCode.CLASS_NOT_FOUND -> BridgeErrorCode.CLASS_NOT_FOUND
        ReflectionErrorCode.METHOD_NOT_FOUND -> BridgeErrorCode.METHOD_NOT_FOUND
        ReflectionErrorCode.HANDLE_NOT_FOUND -> BridgeErrorCode.HANDLE_NOT_FOUND
        ReflectionErrorCode.INVALID_ARGS -> BridgeErrorCode.INVALID_ARGS
        ReflectionErrorCode.INVOCATION_ERROR -> BridgeErrorCode.INVOCATION_ERROR
        ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED -> BridgeErrorCode.RESOURCE_LIMIT_EXCEEDED
        ReflectionErrorCode.CANCELLED -> BridgeErrorCode.CANCELLED
        ReflectionErrorCode.INTERNAL_ERROR -> BridgeErrorCode.INTERNAL_ERROR
    }
}
