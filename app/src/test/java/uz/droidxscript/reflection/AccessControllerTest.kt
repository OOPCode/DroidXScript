package uz.droidxscript.reflection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLClassLoader

class AccessControllerTest {

    private class CustomTestClassLoader : ClassLoader()

    @Suppress("unused")
    class FieldTarget {
        @JvmField
        var mutableValue: Int = 1

        @JvmField
        val finalValue: Int = 2

        companion object {
            @JvmField
            var mutableStatic: String = "a"

            @JvmField
            val finalStatic: String = "b"
        }
    }

    @Test
    fun fullHostAccess_isDefault_allowsBroadApis_andBlocksHostSurvivalCalls() {
        val fullController = AccessController()
        assertEquals(ReflectionAccessMode.FULL_HOST_ACCESS, fullController.policy.mode)
        val fullResolver = ClassResolver(fullController)

        // Broad Android / JVM / androidx classes and services are allowed
        fullController.checkClassName("android.app.Activity")
        fullController.checkClassName("android.bluetooth.BluetoothAdapter")
        fullController.checkClassName("java.io.File")
        fullController.checkClassName("java.lang.Runtime")
        fullController.checkSystemService("connectivity")
        fullController.checkSystemService("activity")
        fullController.checkSystemService("vibrator")
        fullController.checkListenerClassName("java.lang.Runnable")
        assertEquals(java.io.File::class.java, fullResolver.resolve("java.io.File"))

        // Host-survival methods remain strictly blocked
        val systemClass = System::class.java
        assertAccessDenied {
            fullController.checkMethod(systemClass, systemClass.getMethod("exit", Int::class.javaPrimitiveType))
        }
        assertAccessDenied {
            fullController.checkMethodNameNotDenied(systemClass, "halt")
        }
        val runtimeClass = Runtime::class.java
        assertAccessDenied {
            fullController.checkMethod(runtimeClass, runtimeClass.getMethod("exit", Int::class.javaPrimitiveType))
        }
        assertAccessDenied {
            fullController.checkMethod(runtimeClass, runtimeClass.getMethod("halt", Int::class.javaPrimitiveType))
        }
        assertAccessDenied {
            fullController.checkMethod(Any::class.java, Any::class.java.getMethod("wait"))
        }
        assertAccessDenied {
            fullController.checkMethod(Any::class.java, Any::class.java.getMethod("notify"))
        }

        // Field writes allowed on non-final fields, denied on final fields
        fullController.checkFieldWrite(FieldTarget::class.java, FieldTarget::class.java.getField("mutableValue"))
        fullController.checkFieldWrite(FieldTarget::class.java, FieldTarget::class.java.getField("mutableStatic"))
        assertAccessDenied {
            fullController.checkFieldWrite(FieldTarget::class.java, FieldTarget::class.java.getField("finalValue"))
        }
        assertAccessDenied {
            fullController.checkFieldWrite(FieldTarget::class.java, FieldTarget::class.java.getField("finalStatic"))
        }
    }

    @Test
    fun strictMode_allowlistedPackagesAndClasses_passValidation() {
        val accessController = AccessController(ReflectionPolicy.strict())
        val classResolver = ClassResolver(accessController)

        accessController.checkClassName("android.hardware.SensorManager")
        accessController.checkClassName("android.os.Build")
        accessController.checkClassName("android.os.Build\$VERSION")
        accessController.checkClassName("android.net.Uri")
        accessController.checkClassName("android.net.Uri\$StringUri")
        accessController.checkClassName("android.content.Context")
        accessController.checkClassName("java.lang.Math")
        accessController.checkClassName("java.util.ArrayList")
        accessController.checkClassName("java.time.Instant")

        assertEquals(Math::class.java, classResolver.resolve("java.lang.Math"))
        assertEquals(java.util.ArrayList::class.java, classResolver.resolve("java.util.ArrayList"))
        assertEquals(java.lang.Integer.TYPE, classResolver.resolve("int"))
        assertEquals(IntArray::class.java, classResolver.resolve("int[]"))
    }

    @Test
    fun strictMode_denylistedClassesAndPackages_failWithAccessDenied() {
        val accessController = AccessController(ReflectionPolicy.strict())
        val classResolver = ClassResolver(accessController)

        val deniedNames = listOf(
            "java.lang.Runtime",
            "java.lang.ProcessBuilder",
            "java.lang.Process",
            "java.lang.ClassLoader",
            "dalvik.system.DexClassLoader",
            "dalvik.system.PathClassLoader",
            "java.lang.reflect.Method",
            "java.lang.reflect.Field",
            "java.lang.reflect.Proxy",
            "[Ljava.lang.Runtime;",
            "java.lang.Runtime[]",
            "java.lang.Thread",
            "java.util.concurrent.Executors",
            "android.os.Process",
            "android.os.Binder",
            "android.os.SystemProperties",
            "java.io.File",
        )

        for (name in deniedNames) {
            val err = assertAccessDenied { classResolver.resolve(name) }
            assertEquals("Expected ACCESS_DENIED for $name", ReflectionErrorCode.ACCESS_DENIED, err.code)
        }

        // Subclasses of ClassLoader (even loaded already) must also be rejected
        assertAccessDenied { accessController.checkLoadedClass(URLClassLoader::class.java) }
        assertAccessDenied { accessController.checkLoadedClass(CustomTestClassLoader::class.java) }
    }

    @Test
    fun strictMode_systemAndClassDangerousMethods_failWithAccessDenied_whileSafeMethodsPass() {
        val accessController = AccessController(ReflectionPolicy.strict())
        val systemClass = System::class.java
        assertAccessDenied {
            accessController.checkMethod(
                systemClass,
                systemClass.getMethod("exit", Int::class.javaPrimitiveType),
            )
        }
        assertAccessDenied {
            accessController.checkMethod(
                systemClass,
                systemClass.getMethod("load", String::class.java),
            )
        }
        assertAccessDenied {
            accessController.checkMethod(
                systemClass,
                systemClass.getMethod("loadLibrary", String::class.java),
            )
        }
        assertAccessDenied {
            accessController.checkMethod(
                systemClass,
                systemClass.getMethod("setProperty", String::class.java, String::class.java),
            )
        }
        assertAccessDenied {
            accessController.checkMethod(
                systemClass,
                systemClass.getMethod("setSecurityManager", SecurityManager::class.java),
            )
        }

        // Safe System method passes
        accessController.checkMethod(systemClass, systemClass.getMethod("currentTimeMillis"))

        val classClass = Class::class.java
        assertAccessDenied {
            accessController.checkMethod(classClass, classClass.getMethod("forName", String::class.java))
        }
        val classArrayType = emptyArray<Class<*>>().javaClass
        assertAccessDenied {
            accessController.checkMethod(classClass, classClass.getMethod("getMethod", String::class.java, classArrayType))
        }
        assertAccessDenied {
            accessController.checkMethod(classClass, classClass.getMethod("getDeclaredMethod", String::class.java, classArrayType))
        }
        assertAccessDenied {
            accessController.checkMethod(classClass, classClass.getMethod("getField", String::class.java))
        }
        assertAccessDenied {
            accessController.checkMethod(classClass, classClass.getMethod("getDeclaredField", String::class.java))
        }
        assertAccessDenied {
            accessController.checkMethod(classClass, classClass.getMethod("getClassLoader"))
        }
        assertAccessDenied {
            accessController.checkMethod(classClass, classClass.getMethod("newInstance"))
        }

        // Safe Class metadata method passes
        accessController.checkMethod(classClass, classClass.getMethod("getName"))
    }

    @Test
    fun strictMode_systemServicesAndCustomPolicy_areEnforcedAccurately() {
        val accessController = AccessController(ReflectionPolicy.strict())
        accessController.checkSystemService("sensor")
        accessController.checkSystemService("clipboard")
        accessController.checkSystemService("battery")

        assertAccessDenied { accessController.checkSystemService("activity") }
        assertAccessDenied { accessController.checkSystemService("package") }
        assertAccessDenied { accessController.checkSystemService("") }

        val customPolicy = ReflectionPolicy.strict().copy(
            allowedPackagePrefixes = emptySet(),
            allowedClasses = setOf("java.lang.String"),
            allowedSystemServices = setOf("custom_svc"),
        )
        val customController = AccessController(customPolicy)
        customController.checkClassName("java.lang.String")
        customController.checkSystemService("custom_svc")
        assertAccessDenied { customController.checkClassName("java.lang.Math") }
        assertAccessDenied { customController.checkSystemService("sensor") }
    }

    @Test
    fun dynamicModeSwitching_transitionsBetweenFullHostAccessAndStrict() {
        val runtime = ReflectionRuntime(appContext = null)
        assertEquals(ReflectionAccessMode.FULL_HOST_ACCESS, runtime.accessMode)

        // Full access allows Runtime and general services
        runtime.accessController.checkClassName("java.lang.Runtime")
        runtime.accessController.checkSystemService("activity")

        // Switch dynamically to STRICT
        runtime.setAccessMode(ReflectionAccessMode.STRICT)
        assertEquals(ReflectionAccessMode.STRICT, runtime.accessMode)
        assertAccessDenied { runtime.accessController.checkClassName("java.lang.Runtime") }
        assertAccessDenied { runtime.accessController.checkSystemService("activity") }
        runtime.accessController.checkClassName("android.os.Build")

        // Switch dynamically back to FULL_HOST_ACCESS
        runtime.setAccessMode(ReflectionAccessMode.FULL_HOST_ACCESS)
        assertEquals(ReflectionAccessMode.FULL_HOST_ACCESS, runtime.accessMode)
        runtime.accessController.checkClassName("java.lang.Runtime")
        runtime.accessController.checkSystemService("activity")
    }

    @Test
    fun perSessionPolicies_isolateCustomStrictAllowlistFromConcurrentFullAccessSession() {
        val controller = AccessController(ReflectionPolicy.fullHostAccess())
        val customStrict = ReflectionPolicy.strict().copy(
            allowedClasses = ReflectionPolicy.DEFAULT_ALLOWED_CLASSES + "java.net.URI",
        )
        controller.setSessionPolicy("session-strict", customStrict)
        controller.setSessionPolicy("session-full", ReflectionPolicy.fullHostAccess())

        controller.withSession("session-strict") {
            assertEquals(ReflectionAccessMode.STRICT, controller.policy.mode)
            controller.checkClassName("java.net.URI")
            assertAccessDenied { controller.checkClassName("java.lang.Runtime") }
        }

        controller.withSession("session-full") {
            assertEquals(ReflectionAccessMode.FULL_HOST_ACCESS, controller.policy.mode)
            controller.checkClassName("java.lang.Runtime")
        }

        controller.clearSessionPolicy("session-strict")
        assertEquals(ReflectionAccessMode.FULL_HOST_ACCESS, controller.policyForSession("session-strict").mode)
    }

    private inline fun assertAccessDenied(block: () -> Unit): ReflectionException {
        val caught = runCatching(block).exceptionOrNull()
        assertTrue("Expected ReflectionException(ACCESS_DENIED), got $caught", caught is ReflectionException)
        val re = caught as ReflectionException
        assertEquals(ReflectionErrorCode.ACCESS_DENIED, re.code)
        return re
    }
}
