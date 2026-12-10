package uz.droidxscript.bridge

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.TimeZone

/**
 * Host representation of Android device metadata returned by `droidx.device.getInfo()`.
 */
data class DeviceInfo(
    val androidVersion: String,
    val sdkLevel: Int,
    val manufacturer: String,
    val model: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("androidVersion", androidVersion)
        .put("sdkLevel", sdkLevel)
        .put("manufacturer", manufacturer)
        .put("model", model)
}

/**
 * Host representation of battery telemetry returned by `droidx.device.getBattery()`.
 */
data class BatteryInfo(
    val level: Int,
    val isCharging: Boolean,
    val status: String,
    val plugged: String,
    val temperatureC: Double?,
    val voltageMv: Int,
    val health: String,
    val present: Boolean,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("level", level)
        .put("isCharging", isCharging)
        .put("status", status)
        .put("plugged", plugged)
        .put("temperatureC", temperatureC ?: JSONObject.NULL)
        .put("voltageMv", voltageMv)
        .put("health", health)
        .put("present", present)
}

/**
 * Host representation of active network metadata returned by `droidx.device.getNetwork()`.
 */
data class NetworkInfo(
    val connected: Boolean,
    val validated: Boolean,
    val metered: Boolean,
    val transport: String,
    val transports: List<String>,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("connected", connected)
        .put("validated", validated)
        .put("metered", metered)
        .put("transport", transport)
        .put("transports", JSONArray(transports))
}

/**
 * Host representation of locale and timezone metadata returned by `droidx.device.getLocale()`.
 */
data class LocaleInfo(
    val languageTag: String,
    val language: String,
    val country: String,
    val displayName: String,
    val timezoneId: String,
    val timezoneOffsetMs: Int,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("languageTag", languageTag)
        .put("language", language)
        .put("country", country)
        .put("displayName", displayName)
        .put("timezoneId", timezoneId)
        .put("timezoneOffsetMs", timezoneOffsetMs)
}

/**
 * Kotlin-side implementation of the `device.*` host capability.
 * Keeps Android platform APIs isolated from the JavaScript runtime.
 */
class DeviceApiHandler(
    private val batteryProvider: () -> BatteryInfo = { defaultBatteryInfo(null) },
    private val networkProvider: () -> NetworkInfo = { defaultNetworkInfo(null) },
    private val localeProvider: () -> LocaleInfo = { defaultLocaleInfo() },
    private val infoProvider: () -> DeviceInfo = { defaultDeviceInfo() },
) {
    constructor(context: Context) : this(
        batteryProvider = { defaultBatteryInfo(context.applicationContext) },
        networkProvider = { defaultNetworkInfo(context.applicationContext) },
        localeProvider = { defaultLocaleInfo() },
        infoProvider = { defaultDeviceInfo() },
    )

    fun getInfoJson(): JSONObject = infoProvider().toJson()

    fun getBatteryJson(): JSONObject = batteryProvider().toJson()

    fun getNetworkJson(): JSONObject = networkProvider().toJson()

    fun getLocaleJson(): JSONObject = localeProvider().toJson()

    companion object {
        private fun defaultDeviceInfo(): DeviceInfo = DeviceInfo(
            androidVersion = Build.VERSION.RELEASE ?: "unknown",
            sdkLevel = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER ?: "unknown",
            model = Build.MODEL ?: "unknown",
        )

        private fun defaultBatteryInfo(context: Context?): BatteryInfo {
            val intent = context?.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?: return BatteryInfo(
                    level = -1,
                    isCharging = false,
                    status = "unknown",
                    plugged = "unknown",
                    temperatureC = null,
                    voltageMv = -1,
                    health = "unknown",
                    present = false,
                )

            val rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val level = if (rawLevel >= 0 && scale > 0) (rawLevel * 100) / scale else -1

            val statusCode = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            val status = when (statusCode) {
                BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> "discharging"
                BatteryManager.BATTERY_STATUS_FULL -> "full"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "not_charging"
                else -> "unknown"
            }
            val isCharging = statusCode == BatteryManager.BATTERY_STATUS_CHARGING ||
                statusCode == BatteryManager.BATTERY_STATUS_FULL

            val pluggedCode = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val plugged = when {
                pluggedCode == 0 -> "none"
                (pluggedCode and BatteryManager.BATTERY_PLUGGED_AC) != 0 -> "ac"
                (pluggedCode and BatteryManager.BATTERY_PLUGGED_USB) != 0 -> "usb"
                (pluggedCode and BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0 -> "wireless"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    (pluggedCode and BatteryManager.BATTERY_PLUGGED_DOCK) != 0 -> "dock"
                else -> "unknown"
            }

            val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            val temperatureC = if (tempTenths != Int.MIN_VALUE) tempTenths / 10.0 else null
            val voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
            val healthCode = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)
            val health = when (healthCode) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheat"
                BatteryManager.BATTERY_HEALTH_DEAD -> "dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "over_voltage"
                BatteryManager.BATTERY_HEALTH_COLD -> "cold"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "failure"
                else -> "unknown"
            }
            val present = intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)

            return BatteryInfo(
                level = level,
                isCharging = isCharging,
                status = status,
                plugged = plugged,
                temperatureC = temperatureC,
                voltageMv = voltageMv,
                health = health,
                present = present,
            )
        }

        private fun defaultNetworkInfo(context: Context?): NetworkInfo {
            val cm = context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return NetworkInfo(
                    connected = false,
                    validated = false,
                    metered = false,
                    transport = "none",
                    transports = emptyList(),
                )

            return try {
                val network = cm.activeNetwork
                val caps = network?.let { cm.getNetworkCapabilities(it) }
                if (network == null || caps == null) {
                    NetworkInfo(
                        connected = false,
                        validated = false,
                        metered = false,
                        transport = "none",
                        transports = emptyList(),
                    )
                } else {
                    val transports = buildList {
                        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("wifi")
                        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("cellular")
                        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("ethernet")
                        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("vpn")
                        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) add("bluetooth")
                    }
                    val connected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                        transports.isNotEmpty()
                    val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    val metered = cm.isActiveNetworkMetered
                    val primaryTransport = transports.firstOrNull() ?: if (connected) "other" else "none"

                    NetworkInfo(
                        connected = connected,
                        validated = validated,
                        metered = metered,
                        transport = primaryTransport,
                        transports = transports,
                    )
                }
            } catch (se: SecurityException) {
                throw BridgeException(
                    BridgeErrorCode.PERMISSION_DENIED,
                    "Permission denied reading network state: ${se.message}",
                    se,
                )
            }
        }

        private fun defaultLocaleInfo(): LocaleInfo {
            val locale = Locale.getDefault()
            val tz = TimeZone.getDefault()
            return LocaleInfo(
                languageTag = locale.toLanguageTag(),
                language = locale.language,
                country = locale.country,
                displayName = locale.displayName,
                timezoneId = tz.id,
                timezoneOffsetMs = tz.getOffset(System.currentTimeMillis()),
            )
        }
    }
}
