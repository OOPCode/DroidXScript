package uz.droidxscript.bridge

/**
 * Bridge module exposing read-only Android device metadata under `droidx.device.*`.
 */
class DeviceBridgeModule(
    private val deviceApiHandler: DeviceApiHandler = DeviceApiHandler(),
) : BridgeModule {

    override val namespace: String = "device"

    override fun handlers(): Map<String, BridgeMethodHandler> = mapOf(
        "device.getInfo" to { _, _ -> deviceApiHandler.getInfoJson() },
    )
}
