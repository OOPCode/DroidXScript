package uz.droidxscript.reflection

import org.json.JSONObject

/**
 * Error codes produced by the Reflection-based Android API Runtime subsystem.
 */
enum class ReflectionErrorCode {
    ACCESS_DENIED,
    PERMISSION_DENIED,
    CLASS_NOT_FOUND,
    METHOD_NOT_FOUND,
    HANDLE_NOT_FOUND,
    INVALID_ARGS,
    INVOCATION_ERROR,
    RESOURCE_LIMIT_EXCEEDED,
    CANCELLED,
    INTERNAL_ERROR,
}

/**
 * Typed reflection failure carrying a structured [ReflectionErrorCode].
 */
class ReflectionException(
    val code: ReflectionErrorCode,
    override val message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * Per-invocation session and cancellation metadata supplied by callers.
 */
data class ReflectionRequestContext(
    val sessionId: String,
    val scriptId: String = sessionId,
    val isCancelled: () -> Boolean = { false },
)

/**
 * JSON-serializable descriptor representing a session-scoped native JVM/Android object handle.
 */
data class NativeHandleDescriptor(
    val handleId: String,
    val className: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put(HANDLE_KEY, handleId)
        .put(CLASS_NAME_KEY, className)

    companion object {
        const val HANDLE_KEY = "__droidxHandle"
        const val CLASS_NAME_KEY = "className"
        const val CALLBACK_ID_KEY = "callbackId"
        const val TYPE_HINT_KEY = "__type"
        const val TYPE_VALUE_KEY = "value"
        const val BASE64_KEY = "base64"
    }
}

/**
 * JSON-serializable descriptor for a registered callback/listener native handle.
 */
data class CallbackHandleDescriptor(
    val handleId: String,
    val className: String,
    val callbackId: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put(NativeHandleDescriptor.HANDLE_KEY, handleId)
        .put(NativeHandleDescriptor.CLASS_NAME_KEY, className)
        .put(NativeHandleDescriptor.CALLBACK_ID_KEY, callbackId)
}

/**
 * Inspectable metadata about a native handle or allowlisted Java/Android class.
 */
data class HandleDescription(
    val handleId: String?,
    val className: String,
    val methods: List<String>,
    val fields: List<String>,
)

/**
 * Diagnostic statistics for handles, callbacks, and effective access mode of an active session.
 */
data class ReflectionSessionStats(
    val sessionId: String,
    val accessMode: ReflectionAccessMode,
    val activeHandles: Int,
    val maxHandles: Int,
    val activeCallbacks: Int,
    val maxCallbacks: Int,
)

data class ConstructorSignatureInfo(
    val parameterTypes: List<String>,
    val isVarArgs: Boolean,
)

data class MethodSignatureInfo(
    val name: String,
    val parameterTypes: List<String>,
    val returnType: String,
    val isStatic: Boolean,
    val isVarArgs: Boolean,
)

data class FieldSignatureInfo(
    val name: String,
    val type: String,
    val isStatic: Boolean,
    val isFinal: Boolean,
)

/**
 * Full public class inspection result including constructors, method signatures, and fields.
 */
data class ClassInspection(
    val handleId: String?,
    val className: String,
    val isInterface: Boolean,
    val isEnum: Boolean,
    val constructors: List<ConstructorSignatureInfo>,
    val methods: List<MethodSignatureInfo>,
    val fields: List<FieldSignatureInfo>,
)
