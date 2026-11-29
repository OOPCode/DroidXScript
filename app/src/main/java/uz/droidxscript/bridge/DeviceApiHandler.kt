package uz.droidxscript.bridge

import android.os.Build
import org.json.JSONObject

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
 * Kotlin-side implementation of the `device.*` host capability.
 * Keeps Android platform APIs isolated from the JavaScript runtime.
 */
class DeviceApiHandler(
    private val infoProvider: () -> DeviceInfo = { defaultDeviceInfo() },
) {
    fun getInfoJson(): JSONObject = infoProvider().toJson()

    companion object {
        private fun defaultDeviceInfo(): DeviceInfo = DeviceInfo(
            androidVersion = Build.VERSION.RELEASE ?: "unknown",
            sdkLevel = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER ?: "unknown",
            model = Build.MODEL ?: "unknown",
        )
    }
}
