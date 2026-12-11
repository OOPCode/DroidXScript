package uz.droidxscript.bridge

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import uz.droidxscript.reflection.CallbackEventSink
import uz.droidxscript.reflection.NativeHandleDescriptor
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
        "android.getActivity" to ::handleGetActivity,
        "android.getSystemService" to ::handleGetSystemService,
        "android.newInstance" to ::handleNewInstance,
        "android.invokeStatic" to ::handleInvokeStatic,
        "android.invoke" to ::handleInvoke,
        "android.getStaticField" to ::handleGetStaticField,
        "android.getField" to ::handleGetField,
        "android.setStaticField" to ::handleSetStaticField,
        "android.setField" to ::handleSetField,
        "android.newArray" to ::handleNewArray,
        "android.arrayLength" to ::handleArrayLength,
        "android.arrayGet" to ::handleArrayGet,
        "android.arraySet" to ::handleArraySet,
        "android.arrayToBase64" to ::handleArrayToBase64,
        "android.createCallback" to ::handleCreateCallback,
        "android.createBroadcastReceiver" to ::handleCreateBroadcastReceiver,
        "android.createNetworkCallback" to ::handleCreateNetworkCallback,
        "android.createContentObserver" to ::handleCreateContentObserver,
        "android.release" to ::handleRelease,
        "android.releaseAll" to ::handleReleaseAll,
        "android.describe" to ::handleDescribe,
        "android.inspect" to ::handleInspect,
        "android.getAccessMode" to ::handleGetAccessMode,
    )

    private suspend fun handleGetAccessMode(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        return JSONObject().put("mode", reflectionRuntime.getSessionAccessMode(context.sessionId).name)
    }

    private suspend fun handleGetContext(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val descriptor = mapReflectionCall {
            reflectionRuntime.getContext(context.toReflectionContext())
        }
        return descriptor.toJson()
    }

    private suspend fun handleGetActivity(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val descriptor = mapReflectionCall {
            reflectionRuntime.getActivity(context.toReflectionContext())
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

    private suspend fun handleSetStaticField(context: BridgeContext, args: JSONObject): JSONObject {
        val className = requireNonBlankString(args, "className")
        val field = requireNonBlankString(args, "field")
        val value = requireValueArg(args)
        val mainThread = optionalBoolean(args, "mainThread")
        mapReflectionCall {
            reflectionRuntime.setStaticField(
                requestContext = context.toReflectionContext(),
                className = className,
                fieldName = field,
                rawValue = value,
                mainThread = mainThread,
            )
        }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleSetField(context: BridgeContext, args: JSONObject): JSONObject {
        val handle = requireNonBlankString(args, "handle")
        val field = requireNonBlankString(args, "field")
        val value = requireValueArg(args)
        val mainThread = optionalBoolean(args, "mainThread")
        mapReflectionCall {
            reflectionRuntime.setField(
                requestContext = context.toReflectionContext(),
                handleId = handle,
                fieldName = field,
                rawValue = value,
                mainThread = mainThread,
            )
        }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleNewArray(context: BridgeContext, args: JSONObject): JSONObject {
        val componentType = requireNonBlankString(args, "componentType")
        val length = optionalInt(args, "length")
        val values = if (args.has("values") && args.get("values") != JSONObject.NULL) {
            args.get("values") as? JSONArray ?: throw BridgeException(
                BridgeErrorCode.INVALID_ARGS,
                "Argument 'values' must be an array",
            )
        } else {
            null
        }
        val base64 = if (args.has(NativeHandleDescriptor.BASE64_KEY) && args.get(NativeHandleDescriptor.BASE64_KEY) != JSONObject.NULL) {
            args.get(NativeHandleDescriptor.BASE64_KEY) as? String ?: throw BridgeException(
                BridgeErrorCode.INVALID_ARGS,
                "Argument '${NativeHandleDescriptor.BASE64_KEY}' must be a string",
            )
        } else {
            null
        }
        val descriptor = mapReflectionCall {
            reflectionRuntime.newArray(
                requestContext = context.toReflectionContext(),
                componentClassName = componentType,
                length = length,
                values = values,
                base64 = base64,
            )
        }
        return descriptor.toJson()
    }

    private suspend fun handleArrayLength(context: BridgeContext, args: JSONObject): JSONObject {
        val handle = requireNonBlankString(args, "handle")
        val len = mapReflectionCall {
            reflectionRuntime.arrayLength(context.toReflectionContext(), handle)
        }
        return JSONObject().put("length", len)
    }

    private suspend fun handleArrayGet(context: BridgeContext, args: JSONObject): JSONObject {
        val handle = requireNonBlankString(args, "handle")
        val index = requireInt(args, "index")
        val value = mapReflectionCall {
            reflectionRuntime.arrayGet(context.toReflectionContext(), handle, index)
        }
        return JSONObject().put("value", value)
    }

    private suspend fun handleArraySet(context: BridgeContext, args: JSONObject): JSONObject {
        val handle = requireNonBlankString(args, "handle")
        val index = requireInt(args, "index")
        val value = requireValueArg(args)
        mapReflectionCall {
            reflectionRuntime.arraySet(context.toReflectionContext(), handle, index, value)
        }
        return JSONObject().put("ok", true)
    }

    private suspend fun handleArrayToBase64(context: BridgeContext, args: JSONObject): JSONObject {
        val handle = requireNonBlankString(args, "handle")
        val b64 = mapReflectionCall {
            reflectionRuntime.arrayToBase64(context.toReflectionContext(), handle)
        }
        return JSONObject().put(NativeHandleDescriptor.BASE64_KEY, b64)
    }

    private suspend fun handleCreateCallback(context: BridgeContext, args: JSONObject): JSONObject {
        val interfaceName = requireNonBlankString(args, "interfaceName")
        val descriptor = mapReflectionCall {
            reflectionRuntime.createCallbackProxy(
                requestContext = context.toReflectionContext(),
                interfaceClassName = interfaceName,
                eventSink = callbackSink(context),
            )
        }
        return descriptor.toJson()
    }

    private suspend fun handleCreateBroadcastReceiver(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val descriptor = mapReflectionCall {
            reflectionRuntime.createBroadcastReceiver(
                requestContext = context.toReflectionContext(),
                eventSink = callbackSink(context),
            )
        }
        return descriptor.toJson()
    }

    private suspend fun handleCreateNetworkCallback(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val descriptor = mapReflectionCall {
            reflectionRuntime.createNetworkCallback(
                requestContext = context.toReflectionContext(),
                eventSink = callbackSink(context),
            )
        }
        return descriptor.toJson()
    }

    private suspend fun handleCreateContentObserver(
        context: BridgeContext,
        @Suppress("UNUSED_PARAMETER") args: JSONObject,
    ): JSONObject {
        val descriptor = mapReflectionCall {
            reflectionRuntime.createContentObserver(
                requestContext = context.toReflectionContext(),
                eventSink = callbackSink(context),
            )
        }
        return descriptor.toJson()
    }

    private fun callbackSink(context: BridgeContext): CallbackEventSink {
        return CallbackEventSink { _, callbackId, methodName, args ->
            if (!context.isCancelled()) {
                val payload = JSONObject()
                    .put("callbackId", callbackId)
                    .put("method", methodName)
                    .put("args", args)
                context.postEvent("callback", payload)
            }
        }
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
                    reflectionRuntime.describeClass(context.toReflectionContext(), className)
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

    private suspend fun handleInspect(context: BridgeContext, args: JSONObject): JSONObject {
        val rawHandle = args.opt("handle")
        val rawClassName = args.opt("className")
        val inspection = mapReflectionCall {
            when {
                rawHandle != null && rawHandle != JSONObject.NULL -> {
                    val handle = rawHandle as? String
                    if (handle.isNullOrBlank()) {
                        throw BridgeException(
                            BridgeErrorCode.INVALID_ARGS,
                            "Argument 'handle' must be a non-blank string",
                        )
                    }
                    reflectionRuntime.inspectHandle(context.toReflectionContext(), handle)
                }
                rawClassName != null && rawClassName != JSONObject.NULL -> {
                    val className = rawClassName as? String
                    if (className.isNullOrBlank()) {
                        throw BridgeException(
                            BridgeErrorCode.INVALID_ARGS,
                            "Argument 'className' must be a non-blank string",
                        )
                    }
                    reflectionRuntime.inspectClass(context.toReflectionContext(), className)
                }
                else -> {
                    throw BridgeException(
                        BridgeErrorCode.INVALID_ARGS,
                        "Argument 'className' or 'handle' is required",
                    )
                }
            }
        }
        val ctorsJson = JSONArray()
        for (c in inspection.constructors) {
            ctorsJson.put(
                JSONObject()
                    .put("parameterTypes", JSONArray(c.parameterTypes))
                    .put("isVarArgs", c.isVarArgs)
            )
        }
        val methodsJson = JSONArray()
        for (m in inspection.methods) {
            methodsJson.put(
                JSONObject()
                    .put("name", m.name)
                    .put("parameterTypes", JSONArray(m.parameterTypes))
                    .put("returnType", m.returnType)
                    .put("isStatic", m.isStatic)
                    .put("isVarArgs", m.isVarArgs)
            )
        }
        val fieldsJson = JSONArray()
        for (f in inspection.fields) {
            fieldsJson.put(
                JSONObject()
                    .put("name", f.name)
                    .put("type", f.type)
                    .put("isStatic", f.isStatic)
                    .put("isFinal", f.isFinal)
            )
        }
        val out = JSONObject()
            .put("className", inspection.className)
            .put("isInterface", inspection.isInterface)
            .put("isEnum", inspection.isEnum)
            .put("constructors", ctorsJson)
            .put("methods", methodsJson)
            .put("fields", fieldsJson)
        if (inspection.handleId != null) {
            out.put("handle", inspection.handleId)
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

    private fun requireValueArg(args: JSONObject): Any {
        if (!args.has("value")) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument 'value' is required")
        }
        return args.get("value")
    }

    private fun optionalInt(args: JSONObject, key: String): Int? {
        if (!args.has(key) || args.get(key) == JSONObject.NULL) return null
        return requireInt(args, key)
    }

    private fun requireInt(args: JSONObject, key: String): Int {
        if (!args.has(key)) {
            throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument '$key' must be an integer")
        }
        val raw = args.get(key)
        val num = raw as? Number ?: throw BridgeException(
            BridgeErrorCode.INVALID_ARGS,
            "Argument '$key' must be an integer",
        )
        return when (num) {
            is Byte, is Short, is Int -> num.toInt()
            is Long -> {
                if (num !in Int.MIN_VALUE..Int.MAX_VALUE) {
                    throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument '$key' out of Int range")
                }
                num.toInt()
            }
            else -> {
                val d = num.toDouble()
                if (!d.isFinite() || d % 1.0 != 0.0 || d < Int.MIN_VALUE.toDouble() || d > Int.MAX_VALUE.toDouble()) {
                    throw BridgeException(BridgeErrorCode.INVALID_ARGS, "Argument '$key' must be an integer")
                }
                d.toInt()
            }
        }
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
