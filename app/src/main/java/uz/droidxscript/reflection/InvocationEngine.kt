package uz.droidxscript.reflection

import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.ConnectivityManager
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.InvocationTargetException

/**
 * Executes validated constructors, static/instance methods, and public field reads, unwrapping
 * [InvocationTargetException] and mapping platform exceptions to [ReflectionException].
 */
class InvocationEngine(
    private val accessController: AccessController,
    private val classResolver: ClassResolver,
    private val methodResolver: MethodResolver,
    private val objectManager: ObjectManager,
    private val typeConverter: TypeConverter,
    private val asyncCallbackHandler: AsyncCallbackHandler? = null,
) {
    fun newInstance(
        sessionId: String,
        className: String,
        rawArgs: List<TypeConverter.DecodedArg>,
    ): NativeHandleDescriptor {
        val clazz = classResolver.resolve(className)
        if (clazz.isInterface || clazz.isPrimitive || clazz.isArray) {
            throw ReflectionException(
                ReflectionErrorCode.INVALID_ARGS,
                "Cannot instantiate non-concrete class '${clazz.name}'",
            )
        }
        val resolved = methodResolver.resolveConstructor(sessionId, clazz, rawArgs)
        val instance = executeMapped {
            resolved.constructor.newInstance(*resolved.args)
        }
        accessController.checkReturnInstance(instance)
        return objectManager.register(
            sessionId = sessionId,
            instance = instance,
            ownedCloseable = instance is AutoCloseable,
        )
    }

    fun invokeStatic(
        sessionId: String,
        className: String,
        methodName: String,
        rawArgs: List<TypeConverter.DecodedArg>,
    ): Any {
        val clazz = classResolver.resolve(className)
        val resolved = methodResolver.resolveMethod(
            sessionId = sessionId,
            targetClass = clazz,
            methodName = methodName,
            decodedArgs = rawArgs,
            isStatic = true,
        )
        val result = executeMapped {
            resolved.method.invoke(null, *resolved.args)
        }
        return typeConverter.toJs(sessionId, result)
    }

    fun invokeInstance(
        sessionId: String,
        handleId: String,
        methodName: String,
        rawArgs: List<TypeConverter.DecodedArg>,
    ): Any {
        val target = objectManager.requireHandle(sessionId, handleId)
        val resolved = methodResolver.resolveMethod(
            sessionId = sessionId,
            targetClass = target.javaClass,
            methodName = methodName,
            decodedArgs = rawArgs,
            isStatic = false,
        )

        // Enforce service allowlist even when invoke() targets Context.getSystemService(String) directly
        if (resolved.method.name == "getSystemService" &&
            target is Context &&
            resolved.args.size == 1 &&
            resolved.args[0] is String
        ) {
            accessController.checkSystemService(resolved.args[0] as String)
        }

        val result = executeMapped {
            resolved.method.invoke(target, *resolved.args)
        }
        attachCallbackCleanupIfNeeded(sessionId, target, resolved.method.name, resolved.args)
        return typeConverter.toJs(sessionId, result)
    }

    private fun attachCallbackCleanupIfNeeded(
        sessionId: String,
        target: Any,
        methodName: String,
        args: Array<Any?>,
    ) {
        val cbHandler = asyncCallbackHandler ?: return
        when {
            target is Context && methodName == "registerReceiver" -> {
                val receiver = args.firstOrNull { it is BroadcastReceiver } as? BroadcastReceiver ?: return
                cbHandler.addReleaseHookByInstance(sessionId, receiver) {
                    runCatching { target.unregisterReceiver(receiver) }
                }
            }
            target is ConnectivityManager &&
                (methodName == "registerDefaultNetworkCallback" || methodName == "registerNetworkCallback") -> {
                val cb = args.firstOrNull { it is ConnectivityManager.NetworkCallback }
                    as? ConnectivityManager.NetworkCallback ?: return
                cbHandler.addReleaseHookByInstance(sessionId, cb) {
                    runCatching { target.unregisterNetworkCallback(cb) }
                }
            }
            target is ContentResolver && methodName == "registerContentObserver" -> {
                val obs = args.firstOrNull { it is ContentObserver } as? ContentObserver ?: return
                cbHandler.addReleaseHookByInstance(sessionId, obs) {
                    runCatching { target.unregisterContentObserver(obs) }
                }
            }
            target is SensorManager && methodName == "registerListener" -> {
                val listener = args.firstOrNull { it is SensorEventListener } as? SensorEventListener ?: return
                cbHandler.addReleaseHookByInstance(sessionId, listener) {
                    runCatching { target.unregisterListener(listener) }
                }
            }
        }
    }

    fun getStaticField(
        sessionId: String,
        className: String,
        fieldName: String,
    ): Any {
        val clazz = classResolver.resolve(className)
        val field = methodResolver.resolveField(clazz, fieldName, isStatic = true)
        val value = executeMapped {
            field.get(null)
        }
        return typeConverter.toJs(sessionId, value)
    }

    fun getInstanceField(
        sessionId: String,
        handleId: String,
        fieldName: String,
    ): Any {
        val target = objectManager.requireHandle(sessionId, handleId)
        val field = methodResolver.resolveField(target.javaClass, fieldName, isStatic = false)
        val value = executeMapped {
            field.get(target)
        }
        return typeConverter.toJs(sessionId, value)
    }

    fun setStaticField(
        sessionId: String,
        className: String,
        fieldName: String,
        rawValue: TypeConverter.DecodedArg,
    ) {
        val clazz = classResolver.resolve(className)
        val field = methodResolver.resolveField(clazz, fieldName, isStatic = true)
        accessController.checkFieldWrite(clazz, field)
        val converted = typeConverter.convertArgument(sessionId, rawValue, field.type)
        executeMapped {
            field.set(null, converted)
        }
    }

    fun setInstanceField(
        sessionId: String,
        handleId: String,
        fieldName: String,
        rawValue: TypeConverter.DecodedArg,
    ) {
        val target = objectManager.requireHandle(sessionId, handleId)
        val field = methodResolver.resolveField(target.javaClass, fieldName, isStatic = false)
        accessController.checkFieldWrite(target.javaClass, field)
        val converted = typeConverter.convertArgument(sessionId, rawValue, field.type)
        executeMapped {
            field.set(target, converted)
        }
    }

    fun newArray(
        sessionId: String,
        componentClassName: String,
        length: Int? = null,
        values: JSONArray? = null,
        base64: String? = null,
    ): NativeHandleDescriptor {
        val componentClass = classResolver.resolve(componentClassName)
        if (componentClass == Void.TYPE) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Cannot create an array of void")
        }
        val maxLen = if (componentClass == java.lang.Byte.TYPE) {
            MAX_BYTE_ARRAY_SIZE
        } else {
            typeConverter.maxCollectionSize
        }

        val arrayInstance: Any = when {
            base64 != null -> {
                if (componentClass != java.lang.Byte.TYPE) {
                    throw ReflectionException(
                        ReflectionErrorCode.INVALID_ARGS,
                        "Base64 array initialization is only supported for 'byte' arrays",
                    )
                }
                val bytes = typeConverter.decodeBase64(base64)
                if (bytes.size > MAX_BYTE_ARRAY_SIZE) {
                    throw ReflectionException(
                        ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                        "Byte array length (${bytes.size}) exceeds limit ($MAX_BYTE_ARRAY_SIZE)",
                    )
                }
                bytes
            }
            values != null -> {
                val len = values.length()
                if (len > maxLen) {
                    throw ReflectionException(
                        ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                        "Array length ($len) exceeds limit ($maxLen)",
                    )
                }
                val arr = executeMapped { ReflectArray.newInstance(componentClass, len) }
                for (i in 0 until len) {
                    val elemArg = typeConverter.unwrapArgument(sessionId, values.get(i))
                    val converted = typeConverter.convertArgument(sessionId, elemArg, componentClass)
                    ReflectArray.set(arr, i, converted)
                }
                arr
            }
            length != null -> {
                if (length < 0) {
                    throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Array length must be non-negative")
                }
                if (length > maxLen) {
                    throw ReflectionException(
                        ReflectionErrorCode.RESOURCE_LIMIT_EXCEEDED,
                        "Array length ($length) exceeds limit ($maxLen)",
                    )
                }
                executeMapped { ReflectArray.newInstance(componentClass, length) }
            }
            else -> throw ReflectionException(
                ReflectionErrorCode.INVALID_ARGS,
                "newArray requires length, values, or base64",
            )
        }

        accessController.checkReturnInstance(arrayInstance)
        return objectManager.register(sessionId, arrayInstance, ownedCloseable = false)
    }

    fun arrayLength(sessionId: String, handleId: String): Int {
        val arr = requireArrayHandle(sessionId, handleId)
        return ReflectArray.getLength(arr)
    }

    fun arrayGet(sessionId: String, handleId: String, index: Int): Any {
        val arr = requireArrayHandle(sessionId, handleId)
        val len = ReflectArray.getLength(arr)
        if (index < 0 || index >= len) {
            throw ReflectionException(
                ReflectionErrorCode.INVALID_ARGS,
                "Array index $index out of bounds for length $len",
            )
        }
        return typeConverter.toJs(sessionId, ReflectArray.get(arr, index))
    }

    fun arraySet(
        sessionId: String,
        handleId: String,
        index: Int,
        rawValue: TypeConverter.DecodedArg,
    ) {
        val arr = requireArrayHandle(sessionId, handleId)
        val len = ReflectArray.getLength(arr)
        if (index < 0 || index >= len) {
            throw ReflectionException(
                ReflectionErrorCode.INVALID_ARGS,
                "Array index $index out of bounds for length $len",
            )
        }
        val componentType = arr.javaClass.componentType
            ?: throw ReflectionException(ReflectionErrorCode.INTERNAL_ERROR, "Missing array component type")
        val converted = typeConverter.convertArgument(sessionId, rawValue, componentType)
        ReflectArray.set(arr, index, converted)
    }

    fun arrayToBase64(sessionId: String, handleId: String): String {
        val instance = objectManager.requireHandle(sessionId, handleId)
        val bytes = instance as? ByteArray ?: throw ReflectionException(
            ReflectionErrorCode.INVALID_ARGS,
            "Handle '$handleId' (${instance.javaClass.name}) is not a byte[]",
        )
        return typeConverter.encodeBase64(bytes)
    }

    private fun requireArrayHandle(sessionId: String, handleId: String): Any {
        val instance = objectManager.requireHandle(sessionId, handleId)
        if (!instance.javaClass.isArray) {
            throw ReflectionException(
                ReflectionErrorCode.INVALID_ARGS,
                "Handle '$handleId' (${instance.javaClass.name}) is not an array",
            )
        }
        return instance
    }

    private inline fun <T> executeMapped(block: () -> T): T {
        return try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (re: ReflectionException) {
            throw re
        } catch (ite: InvocationTargetException) {
            throw mapThrowable(ite.targetException ?: ite)
        } catch (t: Throwable) {
            throw mapThrowable(t)
        }
    }

    private fun mapThrowable(t: Throwable): ReflectionException {
        if (t is ReflectionException) return t
        val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
        return when (t) {
            is SecurityException -> ReflectionException(
                ReflectionErrorCode.PERMISSION_DENIED,
                "Permission denied: $message",
                t,
            )
            is NoSuchMethodException, is NoSuchFieldException -> ReflectionException(
                ReflectionErrorCode.METHOD_NOT_FOUND,
                message,
                t,
            )
            is ClassNotFoundException -> ReflectionException(
                ReflectionErrorCode.CLASS_NOT_FOUND,
                message,
                t,
            )
            is IllegalArgumentException -> ReflectionException(
                ReflectionErrorCode.INVALID_ARGS,
                message,
                t,
            )
            is IllegalAccessException -> ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Access denied: $message",
                t,
            )
            else -> ReflectionException(
                ReflectionErrorCode.INVOCATION_ERROR,
                "${t.javaClass.simpleName}: $message",
                t,
            )
        }
    }

    companion object {
        const val MAX_BYTE_ARRAY_SIZE = TypeConverter.MAX_BYTE_ARRAY_SIZE
    }
}
