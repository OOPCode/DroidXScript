package uz.droidxscript.platform

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat

enum class PermissionCategory(val label: String) {
    RUNTIME("Runtime"),
    SPECIAL("Special"),
    NORMAL("Normal"),
}

enum class SpecialPermissionKind {
    BATTERY_OPTIMIZATION,
    OVERLAY,
    WRITE_SETTINGS,
    EXACT_ALARM,
    USAGE_STATS,
    ALL_FILES_ACCESS,
    APP_DETAILS,
}

data class PermissionDefinition(
    val permission: String,
    val title: String,
    val description: String,
    val category: PermissionCategory,
    val minSdk: Int = 26,
    val maxSdk: Int = Int.MAX_VALUE,
    val specialKind: SpecialPermissionKind? = null,
) {
    fun isApplicable(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt in minSdk..maxSdk
}

data class PermissionStatusItem(
    val definition: PermissionDefinition,
    val granted: Boolean,
    val applicable: Boolean,
)

/**
 * Catalog and evaluator for all declared DroidXScript permissions (Runtime, Special System Settings,
 * and Normal install-time permissions), plus Doze/Battery optimization helpers.
 */
object PermissionCatalog {

    val definitions: List<PermissionDefinition> = listOf(
        // Special permissions
        PermissionDefinition(
            permission = Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            title = "Ignore Battery Optimizations (Doze Exempt)",
            description = "Prevents Doze / standby throttling for uninterrupted background scripts",
            category = PermissionCategory.SPECIAL,
            specialKind = SpecialPermissionKind.BATTERY_OPTIMIZATION,
        ),
        PermissionDefinition(
            permission = Manifest.permission.SYSTEM_ALERT_WINDOW,
            title = "Display Over Other Apps (Overlay)",
            description = "Draw floating windows / overlays from scripts",
            category = PermissionCategory.SPECIAL,
            specialKind = SpecialPermissionKind.OVERLAY,
        ),
        PermissionDefinition(
            permission = Manifest.permission.WRITE_SETTINGS,
            title = "Modify System Settings",
            description = "Adjust brightness, rotation, and system settings via Android APIs",
            category = PermissionCategory.SPECIAL,
            specialKind = SpecialPermissionKind.WRITE_SETTINGS,
        ),
        PermissionDefinition(
            permission = Manifest.permission.SCHEDULE_EXACT_ALARM,
            title = "Schedule Exact Alarms",
            description = "Trigger exact-time alarms on Android 12+",
            category = PermissionCategory.SPECIAL,
            minSdk = 31,
            specialKind = SpecialPermissionKind.EXACT_ALARM,
        ),
        PermissionDefinition(
            permission = Manifest.permission.PACKAGE_USAGE_STATS,
            title = "Usage Access",
            description = "Read foreground app and device usage statistics via UsageStatsManager",
            category = PermissionCategory.SPECIAL,
            specialKind = SpecialPermissionKind.USAGE_STATS,
        ),
        PermissionDefinition(
            permission = Manifest.permission.MANAGE_EXTERNAL_STORAGE,
            title = "All Files Access",
            description = "Direct access to shared external storage beyond app sandbox (Android 11+)",
            category = PermissionCategory.SPECIAL,
            minSdk = 30,
            specialKind = SpecialPermissionKind.ALL_FILES_ACCESS,
        ),

        // Runtime permissions
        PermissionDefinition(
            permission = Manifest.permission.POST_NOTIFICATIONS,
            title = "Post Notifications",
            description = "Required on Android 13+ for script & foreground service notifications",
            category = PermissionCategory.RUNTIME,
            minSdk = 33,
        ),
        PermissionDefinition(
            permission = Manifest.permission.CAMERA,
            title = "Camera",
            description = "Access camera hardware and torchlight via Camera2 / CameraManager",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.RECORD_AUDIO,
            title = "Microphone (Record Audio)",
            description = "Capture audio via AudioRecord / MediaRecorder",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.ACCESS_FINE_LOCATION,
            title = "Precise Location",
            description = "Access GPS and high-accuracy location telemetry",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.ACCESS_COARSE_LOCATION,
            title = "Approximate Location",
            description = "Access network-derived coarse location",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            title = "Background Location",
            description = "Read location from background scripts (requires Foreground Location first)",
            category = PermissionCategory.RUNTIME,
            minSdk = 29,
        ),
        PermissionDefinition(
            permission = Manifest.permission.BLUETOOTH_SCAN,
            title = "Bluetooth Scan",
            description = "Discover nearby Bluetooth / BLE devices (Android 12+)",
            category = PermissionCategory.RUNTIME,
            minSdk = 31,
        ),
        PermissionDefinition(
            permission = Manifest.permission.BLUETOOTH_CONNECT,
            title = "Bluetooth Connect",
            description = "Connect to paired Bluetooth devices (Android 12+)",
            category = PermissionCategory.RUNTIME,
            minSdk = 31,
        ),
        PermissionDefinition(
            permission = Manifest.permission.BLUETOOTH_ADVERTISE,
            title = "Bluetooth Advertise",
            description = "Advertise BLE GATT services (Android 12+)",
            category = PermissionCategory.RUNTIME,
            minSdk = 31,
        ),
        PermissionDefinition(
            permission = Manifest.permission.NEARBY_WIFI_DEVICES,
            title = "Nearby Wi-Fi Devices",
            description = "Discover and connect to nearby Wi-Fi devices (Android 13+)",
            category = PermissionCategory.RUNTIME,
            minSdk = 33,
        ),
        PermissionDefinition(
            permission = Manifest.permission.READ_MEDIA_IMAGES,
            title = "Read Images",
            description = "Read shared device photos via MediaStore (Android 13+)",
            category = PermissionCategory.RUNTIME,
            minSdk = 33,
        ),
        PermissionDefinition(
            permission = Manifest.permission.READ_MEDIA_VIDEO,
            title = "Read Video",
            description = "Read shared device videos via MediaStore (Android 13+)",
            category = PermissionCategory.RUNTIME,
            minSdk = 33,
        ),
        PermissionDefinition(
            permission = Manifest.permission.READ_MEDIA_AUDIO,
            title = "Read Audio",
            description = "Read shared audio files via MediaStore (Android 13+)",
            category = PermissionCategory.RUNTIME,
            minSdk = 33,
        ),
        PermissionDefinition(
            permission = Manifest.permission.READ_EXTERNAL_STORAGE,
            title = "Read External Storage (Legacy)",
            description = "Legacy shared storage read access (Android 8–12)",
            category = PermissionCategory.RUNTIME,
            maxSdk = 32,
        ),
        PermissionDefinition(
            permission = Manifest.permission.WRITE_EXTERNAL_STORAGE,
            title = "Write External Storage (Legacy)",
            description = "Legacy shared storage write access (Android 8–9)",
            category = PermissionCategory.RUNTIME,
            maxSdk = 28,
        ),
        PermissionDefinition(
            permission = Manifest.permission.READ_CONTACTS,
            title = "Read Contacts",
            description = "Query Android ContactsProvider",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.WRITE_CONTACTS,
            title = "Write Contacts",
            description = "Create or update entries in ContactsProvider",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.READ_CALENDAR,
            title = "Read Calendar",
            description = "Query calendar events and reminders",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.WRITE_CALENDAR,
            title = "Write Calendar",
            description = "Insert or modify calendar events",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.BODY_SENSORS,
            title = "Body Sensors",
            description = "Access health / biometric body sensors",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.ACTIVITY_RECOGNITION,
            title = "Physical Activity Recognition",
            description = "Detect step counter and physical motion state (Android 10+)",
            category = PermissionCategory.RUNTIME,
            minSdk = 29,
        ),
        PermissionDefinition(
            permission = Manifest.permission.READ_PHONE_STATE,
            title = "Phone State",
            description = "Read cellular network state and call state via TelephonyManager",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.CALL_PHONE,
            title = "Place Phone Calls",
            description = "Initiate phone calls programmatically",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.READ_CALL_LOG,
            title = "Read Call Log",
            description = "Query call history from CallLog.Calls",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.SEND_SMS,
            title = "Send SMS",
            description = "Send SMS messages via SmsManager",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.READ_SMS,
            title = "Read SMS",
            description = "Query SMS inbox messages",
            category = PermissionCategory.RUNTIME,
        ),
        PermissionDefinition(
            permission = Manifest.permission.RECEIVE_SMS,
            title = "Receive SMS",
            description = "Intercept incoming SMS broadcasts",
            category = PermissionCategory.RUNTIME,
        ),

        // Normal install-time permissions
        PermissionDefinition(
            permission = Manifest.permission.INTERNET,
            title = "Internet Access",
            description = "Outbound HTTP/HTTPS/socket connectivity",
            category = PermissionCategory.NORMAL,
        ),
        PermissionDefinition(
            permission = Manifest.permission.ACCESS_NETWORK_STATE,
            title = "Network State",
            description = "Inspect active Wi-Fi/cellular interfaces",
            category = PermissionCategory.NORMAL,
        ),
        PermissionDefinition(
            permission = Manifest.permission.CHANGE_NETWORK_STATE,
            title = "Change Network State",
            description = "Request network connectivity transitions",
            category = PermissionCategory.NORMAL,
        ),
        PermissionDefinition(
            permission = Manifest.permission.ACCESS_WIFI_STATE,
            title = "Wi-Fi State",
            description = "Read Wi-Fi connection and scan info",
            category = PermissionCategory.NORMAL,
        ),
        PermissionDefinition(
            permission = Manifest.permission.CHANGE_WIFI_STATE,
            title = "Change Wi-Fi State",
            description = "Trigger Wi-Fi scans or state updates within OS rules",
            category = PermissionCategory.NORMAL,
        ),
        PermissionDefinition(
            permission = Manifest.permission.VIBRATE,
            title = "Vibrate",
            description = "Control device vibrator / haptics",
            category = PermissionCategory.NORMAL,
        ),
        PermissionDefinition(
            permission = Manifest.permission.MODIFY_AUDIO_SETTINGS,
            title = "Audio Settings",
            description = "Adjust global audio routing and stream volumes",
            category = PermissionCategory.NORMAL,
        ),
        PermissionDefinition(
            permission = Manifest.permission.NFC,
            title = "NFC",
            description = "Access NFC adapter and tags",
            category = PermissionCategory.NORMAL,
        ),
        PermissionDefinition(
            permission = Manifest.permission.USE_BIOMETRIC,
            title = "Biometric Hardware",
            description = "Authenticate using device biometrics",
            category = PermissionCategory.NORMAL,
            minSdk = 28,
        ),
        PermissionDefinition(
            permission = "com.android.alarm.permission.SET_ALARM",
            title = "Set Alarm Clock",
            description = "Create system AlarmClock alerts",
            category = PermissionCategory.NORMAL,
        ),
        PermissionDefinition(
            permission = Manifest.permission.FOREGROUND_SERVICE,
            title = "Foreground Service",
            description = "Run user-visible persistent background execution service",
            category = PermissionCategory.NORMAL,
            minSdk = 28,
        ),
        PermissionDefinition(
            permission = Manifest.permission.FOREGROUND_SERVICE_SPECIAL_USE,
            title = "Foreground Service (Special Use)",
            description = "Dedicated long-running scripting engine foreground type (Android 14+)",
            category = PermissionCategory.NORMAL,
            minSdk = 34,
        ),
        PermissionDefinition(
            permission = Manifest.permission.WAKE_LOCK,
            title = "Partial Wake Lock",
            description = "Keep CPU awake during opt-in project background execution",
            category = PermissionCategory.NORMAL,
        ),
        PermissionDefinition(
            permission = Manifest.permission.RECEIVE_BOOT_COMPLETED,
            title = "Run At Startup (Boot Completed)",
            description = "Auto-restart opted-in background projects after device reboot",
            category = PermissionCategory.NORMAL,
        ),
        PermissionDefinition(
            permission = Manifest.permission.BLUETOOTH,
            title = "Bluetooth (Legacy)",
            description = "Legacy Bluetooth permission (Android 8–11)",
            category = PermissionCategory.NORMAL,
            maxSdk = 30,
        ),
        PermissionDefinition(
            permission = Manifest.permission.BLUETOOTH_ADMIN,
            title = "Bluetooth Admin (Legacy)",
            description = "Legacy Bluetooth discovery permission (Android 8–11)",
            category = PermissionCategory.NORMAL,
            maxSdk = 30,
        ),
    )

    fun evaluateAll(context: Context): List<PermissionStatusItem> {
        val sdk = Build.VERSION.SDK_INT
        return definitions.map { def ->
            val applicable = def.isApplicable(sdk)
            val granted = if (!applicable) false else isGranted(context, def)
            PermissionStatusItem(
                definition = def,
                granted = granted,
                applicable = applicable,
            )
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    fun isGranted(context: Context, def: PermissionDefinition): Boolean {
        val kind = def.specialKind ?: return ContextCompat.checkSelfPermission(
            context,
            def.permission,
        ) == PackageManager.PERMISSION_GRANTED

        return when (kind) {
            SpecialPermissionKind.BATTERY_OPTIMIZATION -> isIgnoringBatteryOptimizations(context)
            SpecialPermissionKind.OVERLAY -> Settings.canDrawOverlays(context)
            SpecialPermissionKind.WRITE_SETTINGS -> Settings.System.canWrite(context)
            SpecialPermissionKind.EXACT_ALARM -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                    am?.canScheduleExactAlarms() == true
                } else {
                    true
                }
            }
            SpecialPermissionKind.USAGE_STATS -> hasUsageStatsAccess(context)
            SpecialPermissionKind.ALL_FILES_ACCESS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Environment.isExternalStorageManager()
                } else {
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ) == PackageManager.PERMISSION_GRANTED
                }
            }
            SpecialPermissionKind.APP_DETAILS -> true
        }
    }

    @Suppress("DEPRECATION")
    private fun hasUsageStatsAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val uid = Process.myUid()
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, uid, context.packageName)
        } else {
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, uid, context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    @SuppressLint("BatteryLife")
    fun buildSettingsIntent(context: Context, kind: SpecialPermissionKind): Intent {
        val packageUri = Uri.parse("package:${context.packageName}")
        val intent = when (kind) {
            SpecialPermissionKind.BATTERY_OPTIMIZATION -> {
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)
            }
            SpecialPermissionKind.OVERLAY -> {
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)
            }
            SpecialPermissionKind.WRITE_SETTINGS -> {
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, packageUri)
            }
            SpecialPermissionKind.EXACT_ALARM -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)
                } else {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
                }
            }
            SpecialPermissionKind.USAGE_STATS -> {
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            }
            SpecialPermissionKind.ALL_FILES_ACCESS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri)
                } else {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
                }
            }
            SpecialPermissionKind.APP_DETAILS -> {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
            }
        }
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return intent
    }

    fun launchSettingsSafely(context: Context, kind: SpecialPermissionKind): Boolean {
        val primary = buildSettingsIntent(context, kind)
        val launched = runCatching {
            context.startActivity(primary)
            true
        }.getOrDefault(false)
        if (launched) return true

        val fallback = buildSettingsIntent(context, SpecialPermissionKind.APP_DETAILS)
        return runCatching {
            context.startActivity(fallback)
            true
        }.getOrDefault(false)
    }
}
