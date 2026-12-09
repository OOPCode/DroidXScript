package uz.droidxscript.reflection

import android.content.Context
import kotlinx.coroutines.CancellationException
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
        return typeConverter.toJs(sessionId, result)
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
}
