package uz.droidxscript.projects

import org.json.JSONArray
import org.json.JSONObject
import uz.droidxscript.reflection.ReflectionAccessMode
import uz.droidxscript.reflection.ReflectionPolicy

/**
 * Bridge capabilities that can be individually enabled or revoked per project.
 */
enum class BridgeCapability(
    val namespace: String,
    val displayName: String,
    val description: String,
) {
    DEVICE("device", "Device Telemetry", "Read device info, battery, network, and locale"),
    STORAGE("storage", "Key-Value Storage", "Project-isolated JSON key-value store"),
    FS("fs", "Project Data Files", "Read and write files under project data/"),
    HTTP("http", "HTTP Client", "Outbound HTTP/HTTPS requests via droidx.http.*"),
    CLIPBOARD("clipboard", "Clipboard", "Read and write system clipboard text"),
    UI("ui", "Dialogs & Toasts", "Show Material dialogs and Toast messages"),
    CRYPTO("crypto", "Crypto & Hashing", "SHA-256, HMAC, UUID, random bytes, Base64"),
    TIME("time", "Timers & Sleep", "setTimeout, setInterval, sleep, timestamps"),
    MODULES("modules", "Module Loader", "Load project modules via require / droidx.require"),
    PERMISSIONS("permissions", "Android Permissions", "Check and request runtime permissions"),
    NOTIFICATIONS("notifications", "Notifications", "Post and manage Android notifications via droidx.notifications.*"),
    LIFECYCLE("lifecycle", "Background Lifecycle", "Inspect background state, keep-alive, and onStop hooks"),
    SCHEDULER("scheduler", "Job Scheduler", "Schedule one-shot and periodic JobScheduler jobs via droidx.scheduler.*"),
    ENV("env", "Environment & Secrets", "Read per-project environment variables and secrets via droidx.env.*"),
    SERVER("server", "Local HTTP Server", "Host localhost/LAN HTTP endpoints via droidx.server.*"),
    INTENTS("intents", "Android Intents & Sharing", "Open URLs, share text, and inspect launch/share intents via droidx.intents.*"),
    EVENTS("events", "Event Bus & System Triggers", "Emit and subscribe to inter-project and system events via droidx.events.*"),
    ANDROID_REFLECTION("android", "Android API Reflection", "Direct access to Android/JVM APIs via droidx.android.*");

    companion object {
        fun fromNamespace(namespace: String): BridgeCapability? = entries.firstOrNull { it.namespace == namespace }
    }
}

enum class StrictAllowlistCategory(val label: String, val placeholder: String) {
    PACKAGES("Package Prefixes", "e.g. java.net."),
    CLASSES("Classes", "e.g. android.app.Activity"),
    SYSTEM_SERVICES("System Services", "e.g. vibrator"),
    LISTENER_INTERFACES("Listener Interfaces", "e.g. android.hardware.SensorEventListener"),
}

/**
 * User-customizable allowlist applied when a project runs in [ReflectionAccessMode.STRICT].
 */
data class CustomStrictAllowlist(
    val allowedPackagePrefixes: Set<String> = ReflectionPolicy.DEFAULT_ALLOWED_PACKAGE_PREFIXES,
    val allowedClasses: Set<String> = ReflectionPolicy.DEFAULT_ALLOWED_CLASSES,
    val allowedSystemServices: Set<String> = ReflectionPolicy.DEFAULT_ALLOWED_SYSTEM_SERVICES,
    val allowedListenerInterfaces: Set<String> = ReflectionPolicy.DEFAULT_ALLOWED_LISTENER_INTERFACES,
    val allowSubclassFallbackForAndroidFramework: Boolean = true,
) {
    fun toStrictReflectionPolicy(): ReflectionPolicy {
        return ReflectionPolicy.strict().copy(
            allowedPackagePrefixes = allowedPackagePrefixes,
            allowedClasses = allowedClasses,
            allowedSystemServices = allowedSystemServices,
            allowedListenerInterfaces = allowedListenerInterfaces,
            allowSubclassFallbackForAndroidFramework = allowSubclassFallbackForAndroidFramework,
        )
    }

    fun itemsFor(category: StrictAllowlistCategory): List<String> {
        val raw = when (category) {
            StrictAllowlistCategory.PACKAGES -> allowedPackagePrefixes
            StrictAllowlistCategory.CLASSES -> allowedClasses
            StrictAllowlistCategory.SYSTEM_SERVICES -> allowedSystemServices
            StrictAllowlistCategory.LISTENER_INTERFACES -> allowedListenerInterfaces
        }
        return raw.sorted()
    }

    fun addItem(category: StrictAllowlistCategory, rawValue: String): CustomStrictAllowlist {
        val clean = rawValue.trim()
        require(clean.isNotEmpty()) { "Allowlist entry must not be blank" }
        require('\n' !in clean && '\r' !in clean && '\u0000' !in clean) {
            "Allowlist entry contains invalid characters"
        }
        return when (category) {
            StrictAllowlistCategory.PACKAGES -> copy(allowedPackagePrefixes = allowedPackagePrefixes + clean)
            StrictAllowlistCategory.CLASSES -> copy(allowedClasses = allowedClasses + clean)
            StrictAllowlistCategory.SYSTEM_SERVICES -> copy(allowedSystemServices = allowedSystemServices + clean)
            StrictAllowlistCategory.LISTENER_INTERFACES -> copy(allowedListenerInterfaces = allowedListenerInterfaces + clean)
        }
    }

    fun removeItem(category: StrictAllowlistCategory, value: String): CustomStrictAllowlist {
        return when (category) {
            StrictAllowlistCategory.PACKAGES -> copy(allowedPackagePrefixes = allowedPackagePrefixes - value)
            StrictAllowlistCategory.CLASSES -> copy(allowedClasses = allowedClasses - value)
            StrictAllowlistCategory.SYSTEM_SERVICES -> copy(allowedSystemServices = allowedSystemServices - value)
            StrictAllowlistCategory.LISTENER_INTERFACES -> copy(allowedListenerInterfaces = allowedListenerInterfaces - value)
        }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("allowedPackagePrefixes", JSONArray(allowedPackagePrefixes.sorted()))
        .put("allowedClasses", JSONArray(allowedClasses.sorted()))
        .put("allowedSystemServices", JSONArray(allowedSystemServices.sorted()))
        .put("allowedListenerInterfaces", JSONArray(allowedListenerInterfaces.sorted()))
        .put("allowSubclassFallbackForAndroidFramework", allowSubclassFallbackForAndroidFramework)

    companion object {
        fun fromJson(json: JSONObject?): CustomStrictAllowlist {
            if (json == null) return CustomStrictAllowlist()
            return CustomStrictAllowlist(
                allowedPackagePrefixes = parseStringSet(json.optJSONArray("allowedPackagePrefixes"))
                    ?: ReflectionPolicy.DEFAULT_ALLOWED_PACKAGE_PREFIXES,
                allowedClasses = parseStringSet(json.optJSONArray("allowedClasses"))
                    ?: ReflectionPolicy.DEFAULT_ALLOWED_CLASSES,
                allowedSystemServices = parseStringSet(json.optJSONArray("allowedSystemServices"))
                    ?: ReflectionPolicy.DEFAULT_ALLOWED_SYSTEM_SERVICES,
                allowedListenerInterfaces = parseStringSet(json.optJSONArray("allowedListenerInterfaces"))
                    ?: ReflectionPolicy.DEFAULT_ALLOWED_LISTENER_INTERFACES,
                allowSubclassFallbackForAndroidFramework = json.optBoolean(
                    "allowSubclassFallbackForAndroidFramework",
                    true,
                ),
            )
        }

        private fun parseStringSet(array: JSONArray?): Set<String>? {
            if (array == null) return null
            val out = LinkedHashSet<String>(array.length())
            for (i in 0 until array.length()) {
                val item = array.optString(i, "").trim()
                if (item.isNotEmpty()) {
                    out.add(item)
                }
            }
            return out
        }
    }
}

/**
 * Security and capability policy governing a single project (or the standalone REPL).
 */
data class ProjectPolicy(
    val reflectionMode: ReflectionAccessMode = ReflectionAccessMode.FULL_HOST_ACCESS,
    val enabledCapabilities: Set<BridgeCapability> = BridgeCapability.entries.toSet(),
    val strictAllowlist: CustomStrictAllowlist = CustomStrictAllowlist(),
) {
    fun toReflectionPolicy(): ReflectionPolicy = when (reflectionMode) {
        ReflectionAccessMode.FULL_HOST_ACCESS -> ReflectionPolicy.fullHostAccess()
        ReflectionAccessMode.STRICT -> strictAllowlist.toStrictReflectionPolicy()
    }

    fun isNamespaceAllowed(namespace: String): Boolean {
        val cap = BridgeCapability.fromNamespace(namespace) ?: return true
        return cap in enabledCapabilities
    }

    fun withCapability(capability: BridgeCapability, enabled: Boolean): ProjectPolicy {
        val next = if (enabled) {
            enabledCapabilities + capability
        } else {
            enabledCapabilities - capability
        }
        return copy(enabledCapabilities = next)
    }

    fun toJson(): JSONObject = JSONObject()
        .put("version", POLICY_SCHEMA_VERSION)
        .put("reflectionMode", reflectionMode.name)
        .put("enabledCapabilities", JSONArray(enabledCapabilities.map { it.name }.sorted()))
        .put("strictAllowlist", strictAllowlist.toJson())

    companion object {
        const val POLICY_SCHEMA_VERSION = 3

        private val V2_ADDED_CAPABILITIES = setOf(
            BridgeCapability.NOTIFICATIONS,
            BridgeCapability.LIFECYCLE,
            BridgeCapability.SCHEDULER,
        )

        private val V3_ADDED_CAPABILITIES = setOf(
            BridgeCapability.ENV,
            BridgeCapability.SERVER,
            BridgeCapability.INTENTS,
            BridgeCapability.EVENTS,
        )

        fun defaultWithMode(mode: ReflectionAccessMode): ProjectPolicy = ProjectPolicy(reflectionMode = mode)

        fun fromJson(json: JSONObject?): ProjectPolicy {
            if (json == null) return ProjectPolicy()
            val schemaVersion = json.optInt("version", 1)
            val modeName = json.optString("reflectionMode", ReflectionAccessMode.FULL_HOST_ACCESS.name)
            val mode = runCatching { ReflectionAccessMode.valueOf(modeName) }
                .getOrDefault(ReflectionAccessMode.FULL_HOST_ACCESS)

            val enabledCapabilities = if (json.has("enabledCapabilities")) {
                val arr = json.optJSONArray("enabledCapabilities")
                if (arr == null) {
                    BridgeCapability.entries.toSet()
                } else {
                    val parsed = LinkedHashSet<BridgeCapability>()
                    for (i in 0 until arr.length()) {
                        val name = arr.optString(i, "").trim()
                        val cap = BridgeCapability.entries.firstOrNull { it.name == name || it.namespace == name }
                        if (cap != null) parsed.add(cap)
                    }
                    if (schemaVersion < 2) {
                        parsed.addAll(V2_ADDED_CAPABILITIES)
                    }
                    if (schemaVersion < POLICY_SCHEMA_VERSION) {
                        parsed.addAll(V3_ADDED_CAPABILITIES)
                    }
                    parsed
                }
            } else {
                BridgeCapability.entries.toSet()
            }

            return ProjectPolicy(
                reflectionMode = mode,
                enabledCapabilities = enabledCapabilities,
                strictAllowlist = CustomStrictAllowlist.fromJson(json.optJSONObject("strictAllowlist")),
            )
        }
    }
}

enum class ProjectFileArea(val dirName: String, val label: String) {
    SRC("src", "Source (src/)"),
    DATA("data", "Data (data/)"),
}

data class ProjectFileEntry(
    val relativePath: String,
    val area: ProjectFileArea,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val isTextEditable: Boolean,
) {
    companion object {
        private val TEXT_EXTENSIONS = setOf(
            "js", "mjs", "cjs", "json", "txt", "md", "xml",
            "csv", "yaml", "yml", "html", "css", "log", "properties", "ini", "conf",
        )

        fun isTextFileName(name: String): Boolean {
            val ext = name.substringAfterLast('.', "").lowercase()
            return ext in TEXT_EXTENSIONS
        }
    }
}

/**
 * Persistent metadata record for an independent DroidXScript project.
 */
data class ProjectMetadata(
    val id: String,
    val name: String,
    val entryPoint: String = DEFAULT_ENTRY_POINT,
    val isDefault: Boolean = false,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val keepAlive: Boolean = false,
    val autoStartOnBoot: Boolean = false,
    val wakeLock: Boolean = false,
    val restartOnCrash: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("entryPoint", entryPoint)
        .put("isDefault", isDefault)
        .put("createdAtMs", createdAtMs)
        .put("updatedAtMs", updatedAtMs)
        .put("keepAlive", keepAlive)
        .put("autoStartOnBoot", autoStartOnBoot)
        .put("wakeLock", wakeLock)
        .put("restartOnCrash", restartOnCrash)

    companion object {
        const val DEFAULT_ENTRY_POINT = "main.js"

        fun fromJson(json: JSONObject): ProjectMetadata {
            return ProjectMetadata(
                id = json.getString("id"),
                name = json.getString("name"),
                entryPoint = json.optString("entryPoint", DEFAULT_ENTRY_POINT).ifBlank { DEFAULT_ENTRY_POINT },
                isDefault = json.optBoolean("isDefault", false),
                createdAtMs = json.optLong("createdAtMs", 0L),
                updatedAtMs = json.optLong("updatedAtMs", 0L),
                keepAlive = json.optBoolean("keepAlive", false),
                autoStartOnBoot = json.optBoolean("autoStartOnBoot", false),
                wakeLock = json.optBoolean("wakeLock", false),
                restartOnCrash = json.optBoolean("restartOnCrash", false),
            )
        }
    }
}
