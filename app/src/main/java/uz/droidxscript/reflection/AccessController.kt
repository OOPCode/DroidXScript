package uz.droidxscript.reflection

import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Controls how [AccessController] authorizes Android/JVM classes, members, system services, and callbacks.
 */
enum class ReflectionAccessMode {
    /** Explicit allowlist + broad denylist mode for sandboxed/restricted policies. */
    STRICT,

    /** Full access to public host Android/JVM APIs within OS permission boundaries, blocking only host-survival calls. */
    FULL_HOST_ACCESS,
}

/**
 * Declarative security policy controlling allowlisted and denylisted classes, packages,
 * members, listener interfaces, and `Context.getSystemService` names.
 *
 * Explicit denylist rules always take precedence over allowlist rules.
 */
data class ReflectionPolicy(
    val mode: ReflectionAccessMode = ReflectionAccessMode.FULL_HOST_ACCESS,
    val deniedPackagePrefixes: Set<String> = emptySet(),
    val deniedClasses: Set<String> = emptySet(),
    val deniedMethodsByClass: Map<String, Set<String>> = HOST_SURVIVAL_DENIED_METHODS,
    val deniedFieldsByClass: Map<String, Set<String>> = emptyMap(),
    val allowedMethodsByClass: Map<String, Set<String>> = emptyMap(),
    val allowedPackagePrefixes: Set<String> = emptySet(),
    val allowedClasses: Set<String> = emptySet(),
    val allowedSystemServices: Set<String> = emptySet(),
    val allowedListenerInterfaces: Set<String> = emptySet(),
    val allowSubclassFallbackForAndroidFramework: Boolean = true,
) {
    companion object {
        val HOST_SURVIVAL_DENIED_METHODS = mapOf(
            "*" to setOf("wait", "notify", "notifyAll", "finalize"),
            "java.lang.System" to setOf("exit", "halt"),
            "java.lang.Runtime" to setOf("exit", "halt"),
            "android.os.Process" to setOf("killProcess", "sendSignal", "sendSignalQuiet"),
        )
        val DEFAULT_DENIED_PACKAGE_PREFIXES = setOf(
            "java.lang.reflect.",
            "java.lang.invoke.",
            "dalvik.system.",
            "sun.",
            "com.sun.",
            "jdk.",
            "libcore.",
            "android.os.storage.",
        )

        val DEFAULT_DENIED_CLASSES = setOf(
            "java.lang.Runtime",
            "java.lang.ProcessBuilder",
            "java.lang.Process",
            "java.lang.ProcessHandle",
            "java.lang.ClassLoader",
            "java.lang.Thread",
            "java.lang.ThreadGroup",
            "java.lang.SecurityManager",
            "java.util.ServiceLoader",
            "java.util.Timer",
            "java.util.concurrent.Executors",
            "java.util.concurrent.ThreadPoolExecutor",
            "java.util.concurrent.ScheduledThreadPoolExecutor",
            "java.util.concurrent.ForkJoinPool",
            "android.os.HandlerThread",
            "android.os.AsyncTask",
            "android.os.Process",
            "android.os.Binder",
            "android.os.BinderProxy",
            "android.os.IBinder",
            "android.os.ServiceManager",
            "android.os.Debug",
            "android.os.SystemProperties",
            "android.os.ParcelFileDescriptor",
            "android.os.MemoryFile",
            "android.os.SharedMemory",
            "android.os.FileUtils",
            "android.os.RecoverySystem",
            "android.os.StrictMode",
            "android.os.Trace",
            "android.os.UserManager",
        )

        val DEFAULT_DENIED_METHODS_BY_CLASS = mapOf(
            "*" to setOf("wait", "notify", "notifyAll", "finalize"),
            "java.lang.System" to setOf(
                "exit",
                "halt",
                "load",
                "loadLibrary",
                "mapLibraryName",
                "setSecurityManager",
                "getSecurityManager",
                "setProperty",
                "clearProperty",
                "setProperties",
                "setIn",
                "setOut",
                "setErr",
                "gc",
                "runFinalization",
                "runFinalizersOnExit",
            ),
            "java.lang.Class" to setOf(
                "forName",
                "getMethod",
                "getDeclaredMethod",
                "getMethods",
                "getDeclaredMethods",
                "getField",
                "getDeclaredField",
                "getFields",
                "getDeclaredFields",
                "getConstructor",
                "getDeclaredConstructor",
                "getConstructors",
                "getDeclaredConstructors",
                "getClassLoader",
                "newInstance",
                "getResource",
                "getResourceAsStream",
                "getProtectionDomain",
                "getModule",
                "getClasses",
                "getDeclaredClasses",
            ),
            "android.content.Context" to CONTEXT_DENIED_METHODS,
            "android.content.ContextWrapper" to CONTEXT_DENIED_METHODS,
            "android.app.Application" to CONTEXT_DENIED_METHODS,
            "android.content.Intent" to setOf(
                "setExtrasClassLoader",
                "parseUri",
                "getIntent",
                "getIntentOld",
            ),
        )

        private val CONTEXT_DENIED_METHODS: Set<String>
            get() = setOf(
                "getClassLoader",
                "getBaseContext",
                "getApplicationContext",
                "createPackageContext",
                "createContextForSplit",
                "createConfigurationContext",
                "createDeviceProtectedStorageContext",
                "getFilesDir",
                "getCacheDir",
                "getDataDir",
                "getDir",
                "getCodeCacheDir",
                "getNoBackupFilesDir",
                "getExternalFilesDir",
                "getExternalFilesDirs",
                "getExternalCacheDir",
                "getExternalCacheDirs",
                "getObbDir",
                "getObbDirs",
                "openFileInput",
                "openFileOutput",
                "deleteFile",
                "fileList",
                "getFileStreamPath",
                "databaseList",
                "deleteDatabase",
                "openOrCreateDatabase",
                "getDatabasePath",
                "moveDatabaseFrom",
                "getSharedPreferences",
                "deleteSharedPreferences",
                "moveSharedPreferencesFrom",
                "startActivity",
                "startActivities",
                "startIntentSender",
                "sendBroadcast",
                "sendOrderedBroadcast",
                "sendStickyBroadcast",
                "startService",
                "startForegroundService",
                "stopService",
                "bindService",
                "bindIsolatedService",
            )

        val DEFAULT_ALLOWED_METHODS_BY_CLASS = mapOf(
            "java.lang.Object" to setOf("toString", "hashCode", "equals", "getClass"),
            "java.lang.Class" to setOf(
                "getName",
                "getSimpleName",
                "getCanonicalName",
                "getTypeName",
                "isInstance",
                "isAssignableFrom",
                "isArray",
                "isEnum",
                "isInterface",
                "isPrimitive",
                "getComponentType",
                "toString",
                "hashCode",
                "equals",
            ),
            "java.lang.System" to setOf(
                "currentTimeMillis",
                "nanoTime",
                "identityHashCode",
                "lineSeparator",
                "getProperty",
            ),
        )

        val DEFAULT_ALLOWED_PACKAGE_PREFIXES = setOf(
            "android.os.",
            "android.hardware.",
            "android.media.",
            "android.location.",
            "android.util.",
            "android.text.",
            "android.graphics.",
            "android.content.pm.",
            "java.util.",
            "java.time.",
        )

        val DEFAULT_ALLOWED_CLASSES = setOf(
            "android.content.Context",
            "android.content.ContextWrapper",
            "android.app.Application",
            "android.content.Intent",
            "android.content.ClipboardManager",
            "android.content.ClipData",
            "android.content.ClipData\$Item",
            "android.content.ClipDescription",
            "android.content.ComponentName",
            "android.net.Uri",
            "android.net.ConnectivityManager",
            "android.net.Network",
            "android.net.NetworkCapabilities",
            "android.net.LinkProperties",
            "android.view.WindowManager",
            "android.view.Display",
            "android.view.WindowMetrics",
            "android.app.NotificationManager",
            "android.app.Notification",
            "android.app.NotificationChannel",
            "java.lang.String",
            "java.lang.StringBuilder",
            "java.lang.CharSequence",
            "java.lang.Math",
            "java.lang.StrictMath",
            "java.lang.System",
            "java.lang.Class",
            "java.lang.Enum",
            "java.lang.Number",
            "java.lang.Boolean",
            "java.lang.Byte",
            "java.lang.Short",
            "java.lang.Integer",
            "java.lang.Long",
            "java.lang.Float",
            "java.lang.Double",
            "java.lang.Character",
        )

        val DEFAULT_ALLOWED_SYSTEM_SERVICES = setOf(
            "sensor",
            "battery",
            "connectivity",
            "clipboard",
            "audio",
            "vibrator",
            "window",
            "power",
            "display",
            "notification",
            "location",
        )

        val DEFAULT_ALLOWED_LISTENER_INTERFACES = setOf(
            "android.hardware.SensorEventListener",
            "android.hardware.display.DisplayManager\$DisplayListener",
            "android.media.AudioManager\$OnAudioFocusChangeListener",
            "android.location.LocationListener",
            "android.content.ClipboardManager\$OnPrimaryClipChangedListener",
            "java.lang.Runnable",
        )

        fun fullHostAccess(): ReflectionPolicy = ReflectionPolicy()

        fun strict(): ReflectionPolicy = ReflectionPolicy(
            mode = ReflectionAccessMode.STRICT,
            deniedPackagePrefixes = DEFAULT_DENIED_PACKAGE_PREFIXES,
            deniedClasses = DEFAULT_DENIED_CLASSES,
            deniedMethodsByClass = DEFAULT_DENIED_METHODS_BY_CLASS,
            deniedFieldsByClass = emptyMap(),
            allowedMethodsByClass = DEFAULT_ALLOWED_METHODS_BY_CLASS,
            allowedPackagePrefixes = DEFAULT_ALLOWED_PACKAGE_PREFIXES,
            allowedClasses = DEFAULT_ALLOWED_CLASSES,
            allowedSystemServices = DEFAULT_ALLOWED_SYSTEM_SERVICES,
            allowedListenerInterfaces = DEFAULT_ALLOWED_LISTENER_INTERFACES,
            allowSubclassFallbackForAndroidFramework = true,
        )

        fun default(): ReflectionPolicy = fullHostAccess()
    }
}

/**
 * Enforces explicit denylist and allowlist security rules before class loading, member resolution,
 * invocation, handle registration, or system service lookup.
 */
class AccessController(
    policy: ReflectionPolicy = ReflectionPolicy.default(),
) {
    private val policyRef = AtomicReference(policy)
    private val sessionPolicies = ConcurrentHashMap<String, ReflectionPolicy>()

    @PublishedApi
    internal val activeThreadSessionId = ThreadLocal<String?>()

    val policy: ReflectionPolicy
        get() = activeThreadSessionId.get()?.let { sessionPolicies[it] } ?: policyRef.get()

    fun updatePolicy(newPolicy: ReflectionPolicy) {
        policyRef.set(newPolicy)
    }

    fun setMode(mode: ReflectionAccessMode) {
        val nextPolicy = when (mode) {
            ReflectionAccessMode.FULL_HOST_ACCESS -> ReflectionPolicy.fullHostAccess()
            ReflectionAccessMode.STRICT -> ReflectionPolicy.strict()
        }
        policyRef.set(nextPolicy)
    }

    fun setSessionPolicy(sessionId: String, policy: ReflectionPolicy) {
        sessionPolicies[sessionId] = policy
    }

    fun clearSessionPolicy(sessionId: String) {
        sessionPolicies.remove(sessionId)
    }

    fun clearAllSessionPolicies() {
        sessionPolicies.clear()
    }

    fun policyForSession(sessionId: String): ReflectionPolicy = sessionPolicies[sessionId] ?: policyRef.get()

    inline fun <T> withSession(sessionId: String, block: () -> T): T {
        val prev = activeThreadSessionId.get()
        activeThreadSessionId.set(sessionId)
        return try {
            block()
        } finally {
            if (prev == null) {
                activeThreadSessionId.remove()
            } else {
                activeThreadSessionId.set(prev)
            }
        }
    }
    /**
     * Validates a class name string before calling `Class.forName` so static initializers of
     * blocked or non-allowlisted classes never execute.
     */
    fun checkClassName(rawName: String) {
        val className = rawName.trim()
        if (className.isEmpty()) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Class name must not be blank")
        }
        if (className in PRIMITIVE_ALIAS_NAMES) {
            return
        }
        if (className.endsWith("[]")) {
            val base = className.removeSuffix("[]").trim()
            checkClassName(base)
            return
        }
        if (className.startsWith("[")) {
            checkJvmArrayDescriptor(className)
            return
        }

        if (isExplicitlyDeniedName(className)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Class '$className' is denylisted",
            )
        }
        if (policy.mode == ReflectionAccessMode.STRICT && !isExplicitlyAllowedName(className)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Class '$className' is not in the reflection allowlist",
            )
        }
    }

    /**
     * Validates an already-loaded [Class], including inheritance checks against dangerous
     * hierarchies (`ClassLoader`, `Thread`, `Process`, `Proxy`, `AccessibleObject`) and optional
     * concrete Android framework subclassing of allowlisted framework base classes/interfaces.
     */
    fun checkLoadedClass(clazz: Class<*>) {
        val target = unwrapArrayComponent(clazz)
        if (target.isPrimitive) {
            return
        }
        if (isDeniedClassHierarchy(target)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Class '${target.name}' is denylisted",
            )
        }
        if (policy.mode == ReflectionAccessMode.FULL_HOST_ACCESS || isClassAllowedForRuntimeUse(target)) {
            return
        }
        throw ReflectionException(
            ReflectionErrorCode.ACCESS_DENIED,
            "Class '${target.name}' is not in the reflection allowlist",
        )
    }

    /**
     * Validates whether a native object instance returned by an allowlisted call may be held
     * as a session handle without exposing a denylisted hierarchy.
     */
    fun checkReturnInstance(instance: Any) {
        val target = unwrapArrayComponent(instance.javaClass)
        if (isDeniedClassHierarchy(target)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Returned object of type '${target.name}' is denylisted",
            )
        }
    }

    fun checkSystemService(serviceName: String) {
        if (serviceName.isBlank()) {
            val code = if (policy.mode == ReflectionAccessMode.STRICT) {
                ReflectionErrorCode.ACCESS_DENIED
            } else {
                ReflectionErrorCode.INVALID_ARGS
            }
            throw ReflectionException(code, "System service name must not be blank")
        }
        if (policy.mode == ReflectionAccessMode.STRICT && serviceName !in policy.allowedSystemServices) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "System service '$serviceName' is not allowlisted",
            )
        }
    }

    fun checkConstructor(targetClass: Class<*>, constructor: Constructor<*>) {
        checkLoadedClass(targetClass)
        if (!Modifier.isPublic(targetClass.modifiers) || !Modifier.isPublic(constructor.modifiers)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Constructor on '${targetClass.name}' is not public",
            )
        }
        if (policy.mode == ReflectionAccessMode.STRICT && targetClass.name == "java.lang.Object") {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Direct instantiation of 'java.lang.Object' is not permitted",
            )
        }
    }

    /**
     * Checks whether calling [methodName] on [targetClass] is blocked by an explicit denylist
     * before reporting `METHOD_NOT_FOUND`.
     */
    fun checkMethodNameNotDenied(targetClass: Class<*>, methodName: String) {
        checkLoadedClass(targetClass)
        if (isMethodDeniedInHierarchy(targetClass, methodName)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Method '${targetClass.name}.$methodName' is denylisted",
            )
        }
        if (policy.mode == ReflectionAccessMode.STRICT) {
            val restrictedMethods = policy.allowedMethodsByClass[targetClass.name]
            if (restrictedMethods != null && methodName !in restrictedMethods && !isObjectSafeMethod(methodName)) {
                throw ReflectionException(
                    ReflectionErrorCode.ACCESS_DENIED,
                    "Method '${targetClass.name}.$methodName' is not allowlisted",
                )
            }
        }
    }

    fun checkMethod(targetClass: Class<*>, method: Method, argClasses: List<Class<*>?> = emptyList()) {
        checkLoadedClass(targetClass)
        if (!Modifier.isPublic(method.modifiers)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Method '${targetClass.name}.${method.name}' is not public",
            )
        }
        val declaring = method.declaringClass
        if (!Modifier.isPublic(declaring.modifiers)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Declaring class '${declaring.name}' for method '${method.name}' is not public",
            )
        }
        if (isDeniedClassHierarchy(declaring) && declaring != Any::class.java) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Declaring class '${declaring.name}' is denylisted",
            )
        }

        if (isMethodDeniedInHierarchy(targetClass, method.name) ||
            isMethodDeniedInHierarchy(declaring, method.name)
        ) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Method '${declaring.name}.${method.name}' is denylisted",
            )
        }

        if (policy.mode == ReflectionAccessMode.STRICT) {
            if (!isDeclaringClassAllowedForMember(declaring, method.name)) {
                throw ReflectionException(
                    ReflectionErrorCode.ACCESS_DENIED,
                    "Method '${declaring.name}.${method.name}' is not allowlisted",
                )
            }

            val targetRestricted = policy.allowedMethodsByClass[targetClass.name]
            if (targetRestricted != null && method.name !in targetRestricted) {
                throw ReflectionException(
                    ReflectionErrorCode.ACCESS_DENIED,
                    "Method '${targetClass.name}.${method.name}' is not allowlisted",
                )
            }

            val declaringRestricted = policy.allowedMethodsByClass[declaring.name]
            if (declaringRestricted != null && method.name !in declaringRestricted) {
                throw ReflectionException(
                    ReflectionErrorCode.ACCESS_DENIED,
                    "Method '${declaring.name}.${method.name}' is not allowlisted",
                )
            }

            // Prevent escaping the system service allowlist via Context.getSystemService(Class)
            if (method.name == "getSystemService" &&
                CONTEXT_CLASS_NAMES.any { name ->
                    name == declaring.name || isAssignableToName(targetClass, name)
                }
            ) {
                val paramTypes = method.parameterTypes
                if (paramTypes.size != 1 || paramTypes[0] != String::class.java) {
                    throw ReflectionException(
                        ReflectionErrorCode.ACCESS_DENIED,
                        "Only getSystemService(String) with an allowlisted service name is permitted",
                    )
                }
            }
        }
    }

    fun checkField(targetClass: Class<*>, field: Field) {
        checkLoadedClass(targetClass)
        if (!Modifier.isPublic(field.modifiers) || !Modifier.isPublic(field.declaringClass.modifiers)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Field '${targetClass.name}.${field.name}' is not public",
            )
        }
        val declaring = field.declaringClass
        if (isDeniedClassHierarchy(declaring)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Declaring class '${declaring.name}' for field '${field.name}' is denylisted",
            )
        }
        if (isFieldDeniedInHierarchy(targetClass, field.name) ||
            isFieldDeniedInHierarchy(declaring, field.name)
        ) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Field '${declaring.name}.${field.name}' is denylisted",
            )
        }
        if (policy.mode == ReflectionAccessMode.STRICT &&
            !isDeclaringClassAllowedForMember(declaring, memberName = null)
        ) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Field '${declaring.name}.${field.name}' is not allowlisted",
            )
        }
    }

    fun checkFieldWrite(targetClass: Class<*>, field: Field) {
        checkField(targetClass, field)
        if (Modifier.isFinal(field.modifiers)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Cannot modify final field '${field.declaringClass.name}.${field.name}'",
            )
        }
    }

    fun checkListenerClassName(rawName: String) {
        val className = rawName.trim()
        if (className.isEmpty()) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Listener class name must not be blank")
        }
        if (isExplicitlyDeniedName(className)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Listener interface '$className' is denylisted",
            )
        }
        if (policy.mode == ReflectionAccessMode.STRICT && className !in policy.allowedListenerInterfaces) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Listener interface '$className' is not allowlisted",
            )
        }
    }

    fun checkListenerInterface(iface: Class<*>) {
        if (!iface.isInterface) {
            throw ReflectionException(
                ReflectionErrorCode.INVALID_ARGS,
                "Callback target '${iface.name}' must be an interface",
            )
        }
        if (!Modifier.isPublic(iface.modifiers)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Listener interface '${iface.name}' is not public",
            )
        }
        if (isDeniedClassHierarchy(iface)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Listener interface '${iface.name}' is denylisted",
            )
        }
        if (policy.mode == ReflectionAccessMode.STRICT && iface.name !in policy.allowedListenerInterfaces) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Listener interface '${iface.name}' is not allowlisted",
            )
        }
    }

    fun checkCallbackAdapterClass(className: String) {
        val clean = className.trim()
        if (isExplicitlyDeniedName(clean)) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Callback adapter '$clean' is denylisted",
            )
        }
        if (policy.mode == ReflectionAccessMode.STRICT &&
            clean !in policy.allowedListenerInterfaces &&
            !isExplicitlyAllowedName(clean)
        ) {
            throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Callback adapter '$clean' is not allowlisted",
            )
        }
    }

    private fun checkJvmArrayDescriptor(descriptor: String) {
        var idx = 0
        while (idx < descriptor.length && descriptor[idx] == '[') {
            idx++
        }
        if (idx == 0 || idx >= descriptor.length) {
            throw ReflectionException(ReflectionErrorCode.INVALID_ARGS, "Invalid array class name: $descriptor")
        }
        val rest = descriptor.substring(idx)
        when {
            rest.length == 1 && rest[0] in JVM_PRIMITIVE_TYPE_CODES -> return
            rest.startsWith("L") && rest.endsWith(";") && rest.length > 2 -> {
                checkClassName(rest.substring(1, rest.length - 1))
            }
            else -> throw ReflectionException(
                ReflectionErrorCode.ACCESS_DENIED,
                "Unsupported array class descriptor: $descriptor",
            )
        }
    }

    private fun unwrapArrayComponent(clazz: Class<*>): Class<*> {
        var cur: Class<*> = clazz
        while (cur.isArray) {
            cur = cur.componentType ?: break
        }
        return cur
    }

    private fun isExplicitlyDeniedName(className: String): Boolean {
        if (className in policy.deniedClasses) return true
        return policy.deniedPackagePrefixes.any { className.startsWith(it) }
    }

    private fun isExplicitlyAllowedName(className: String): Boolean {
        if (className in policy.allowedClasses) return true
        if (className.startsWith("android.net.Uri\$")) return "android.net.Uri" in policy.allowedClasses
        return policy.allowedPackagePrefixes.any { className.startsWith(it) }
    }

    private fun isDeniedClassHierarchy(clazz: Class<*>): Boolean {
        if (clazz == Class::class.java) {
            return isExplicitlyDeniedName(clazz.name)
        }
        if (Proxy.isProxyClass(clazz)) {
            return clazz.interfaces.any { isDeniedClassHierarchy(it) }
        }
        if (policy.mode == ReflectionAccessMode.STRICT) {
            if (ClassLoader::class.java.isAssignableFrom(clazz)) return true
            if (Thread::class.java.isAssignableFrom(clazz)) return true
            if (ThreadGroup::class.java.isAssignableFrom(clazz)) return true
            if (Process::class.java.isAssignableFrom(clazz)) return true
        }
        var cur: Class<*>? = clazz
        while (cur != null && cur != Any::class.java) {
            if (isExplicitlyDeniedName(cur.name)) return true
            cur = cur.superclass
        }
        return clazz.interfaces.any { isDeniedClassHierarchy(it) }
    }

    private fun isClassAllowedForRuntimeUse(clazz: Class<*>): Boolean {
        val className = clazz.name
        if (isExplicitlyAllowedName(className)) return true
        if (Proxy.isProxyClass(clazz)) {
            return clazz.interfaces.all { it.name in policy.allowedListenerInterfaces }
        }
        if (policy.allowSubclassFallbackForAndroidFramework &&
            (className.startsWith("android.") || className.startsWith("java."))
        ) {
            return hasExplicitlyAllowedAncestor(clazz)
        }
        return false
    }

    private fun hasExplicitlyAllowedAncestor(clazz: Class<*>): Boolean {
        val visited = HashSet<Class<*>>()
        val queue = ArrayDeque<Class<*>>()
        queue.add(clazz)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (!visited.add(cur)) continue
            if (cur != Any::class.java &&
                cur.name !in MARKER_INTERFACE_NAMES &&
                isExplicitlyAllowedName(cur.name) &&
                !isExplicitlyDeniedName(cur.name)
            ) {
                return true
            }
            cur.superclass?.let { queue.addLast(it) }
            for (iface in cur.interfaces) {
                queue.addLast(iface)
            }
        }
        return false
    }

    private fun isDeclaringClassAllowedForMember(declaring: Class<*>, memberName: String?): Boolean {
        if (declaring == Any::class.java) {
            return memberName != null && memberName in OBJECT_SAFE_METHODS
        }
        if (isExplicitlyAllowedName(declaring.name)) return true
        return policy.allowSubclassFallbackForAndroidFramework &&
            (declaring.name.startsWith("android.") || declaring.name.startsWith("java.")) &&
            hasExplicitlyAllowedAncestor(declaring)
    }

    private fun isMethodDeniedInHierarchy(clazz: Class<*>, methodName: String): Boolean {
        if (methodName in (policy.deniedMethodsByClass["*"] ?: emptySet())) return true
        val visited = HashSet<Class<*>>()
        val queue = ArrayDeque<Class<*>>()
        queue.add(clazz)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (!visited.add(cur)) continue
            val denied = policy.deniedMethodsByClass[cur.name]
            if (denied != null && methodName in denied) {
                return true
            }
            cur.superclass?.let { queue.addLast(it) }
            for (iface in cur.interfaces) {
                queue.addLast(iface)
            }
        }
        return false
    }

    private fun isFieldDeniedInHierarchy(clazz: Class<*>, fieldName: String): Boolean {
        if (fieldName in (policy.deniedFieldsByClass["*"] ?: emptySet())) return true
        val visited = HashSet<Class<*>>()
        val queue = ArrayDeque<Class<*>>()
        queue.add(clazz)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (!visited.add(cur)) continue
            val denied = policy.deniedFieldsByClass[cur.name]
            if (denied != null && fieldName in denied) {
                return true
            }
            cur.superclass?.let { queue.addLast(it) }
            for (iface in cur.interfaces) {
                queue.addLast(iface)
            }
        }
        return false
    }

    private fun isAssignableToName(clazz: Class<*>, targetName: String): Boolean {
        var cur: Class<*>? = clazz
        while (cur != null) {
            if (cur.name == targetName) return true
            cur = cur.superclass
        }
        return false
    }

    private fun isObjectSafeMethod(methodName: String): Boolean = methodName in OBJECT_SAFE_METHODS

    companion object {
        private val PRIMITIVE_ALIAS_NAMES = setOf(
            "boolean",
            "byte",
            "short",
            "int",
            "long",
            "float",
            "double",
            "char",
        )

        private val JVM_PRIMITIVE_TYPE_CODES = setOf('Z', 'B', 'S', 'I', 'J', 'F', 'D', 'C')

        private val OBJECT_SAFE_METHODS = setOf("toString", "hashCode", "equals", "getClass")

        private val CONTEXT_CLASS_NAMES = setOf(
            "android.content.Context",
            "android.content.ContextWrapper",
            "android.app.Application",
        )

        private val MARKER_INTERFACE_NAMES = setOf(
            "java.io.Serializable",
            "java.lang.Cloneable",
            "java.lang.Comparable",
            "java.lang.CharSequence",
            "java.lang.AutoCloseable",
            "java.io.Closeable",
            "android.os.Parcelable",
        )
    }
}
