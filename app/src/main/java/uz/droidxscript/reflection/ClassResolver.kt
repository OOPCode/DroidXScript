package uz.droidxscript.reflection

import java.lang.reflect.Array as ReflectArray
import java.util.concurrent.ConcurrentHashMap

/**
 * Safely resolves JVM/Android classes and primitive type aliases after [AccessController] validation,
 * avoiding `Class.forName` initialization on blocked or un-allowlisted classes.
 */
class ClassResolver(
    private val accessController: AccessController,
    private val classLoader: ClassLoader = ClassResolver::class.java.classLoader
        ?: ClassLoader.getSystemClassLoader(),
) {
    private val cache = ConcurrentHashMap<String, Class<*>>()

    fun resolve(rawClassName: String): Class<*> {
        val className = rawClassName.trim()
        accessController.checkClassName(className)

        PRIMITIVES[className]?.let { return it }

        cache[className]?.let { cached ->
            accessController.checkLoadedClass(cached)
            return cached
        }

        val resolved = if (className.endsWith("[]")) {
            var dimensions = 0
            var base = className
            while (base.endsWith("[]")) {
                dimensions++
                base = base.dropLast(2).trim()
            }
            val componentClass = resolve(base)
            var arrayClass = componentClass
            repeat(dimensions) {
                arrayClass = ReflectArray.newInstance(arrayClass, 0).javaClass
            }
            arrayClass
        } else {
            try {
                Class.forName(className, false, classLoader)
            } catch (e: ClassNotFoundException) {
                throw ReflectionException(
                    ReflectionErrorCode.CLASS_NOT_FOUND,
                    "Class not found: $className",
                    e,
                )
            } catch (e: LinkageError) {
                throw ReflectionException(
                    ReflectionErrorCode.CLASS_NOT_FOUND,
                    "Failed loading class: $className",
                    e,
                )
            }
        }

        accessController.checkLoadedClass(resolved)
        cache.putIfAbsent(className, resolved)
        return resolved
    }

    fun resolveListenerInterface(rawClassName: String): Class<*> {
        val className = rawClassName.trim()
        accessController.checkListenerClassName(className)

        val iface = cache[className] ?: try {
            Class.forName(className, false, classLoader)
        } catch (e: ClassNotFoundException) {
            throw ReflectionException(
                ReflectionErrorCode.CLASS_NOT_FOUND,
                "Listener interface not found: $className",
                e,
            )
        } catch (e: LinkageError) {
            throw ReflectionException(
                ReflectionErrorCode.CLASS_NOT_FOUND,
                "Failed loading listener interface: $className",
                e,
            )
        }

        accessController.checkListenerInterface(iface)
        cache.putIfAbsent(className, iface)
        return iface
    }

    companion object {
        private val PRIMITIVES: Map<String, Class<*>> = mapOf(
            "boolean" to java.lang.Boolean.TYPE,
            "byte" to java.lang.Byte.TYPE,
            "short" to java.lang.Short.TYPE,
            "int" to java.lang.Integer.TYPE,
            "long" to java.lang.Long.TYPE,
            "float" to java.lang.Float.TYPE,
            "double" to java.lang.Double.TYPE,
            "char" to java.lang.Character.TYPE,
        )
    }
}
