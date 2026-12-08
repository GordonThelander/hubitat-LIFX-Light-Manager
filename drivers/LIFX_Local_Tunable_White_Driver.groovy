/*
 * LIFX Local Tunable White
 * Namespace: Hubitat Integrations
 * Version: 1.5.8
 * Parent app: LIFX Light Manager 1.6.13+ (install the app first)
 * Full version history: see git log and the README.
 * Google Home compatibility notes:
 * - Exposes only standard Hubitat light capabilities for this device type.
 * - Custom metadata is kept as attributes only and should not map to Google traits.
 */
metadata {
    definition(name: "LIFX Local Tunable White", namespace: "Hubitat Integrations", author: "Gordon Thelander") {
        capability "Actuator"
        capability "Switch"
        capability "Light"
        capability "SwitchLevel"
        capability "ColorTemperature"
        capability "Refresh"
        capability "Polling"
        capability "Initialize"
        capability "SignalStrength"
        attribute "label", "string"
        attribute "uid", "string"
        attribute "lanIp", "string"
        attribute "hostFirmware", "string"
        attribute "hostFirmwareBuild", "string"
        command "applyDefault"
    }
    preferences {
        input "defaultColorTemperature", "number", title: "Default colour temperature (used by Apply Default)", defaultValue: 3000, range: "1500..9000", required: true
        input "defaultLevel", "number", title: "Default level (used by Apply Default)", defaultValue: 75, range: "0..100", required: true
        input "debugLogging", "bool", title: "Enable debug logging", defaultValue: false, required: false
    }
}

def installed() { initialize() }
def updated() {
    // Debug logging switches itself off an hour after it is turned on.
    if (debugLogging) runIn(3600, "debugLoggingOff") else unschedule("debugLoggingOff")
    initialize()
}

def debugLoggingOff() {
    device.updateSetting("debugLogging", [value: "false", type: "bool"])
    log.info "${device.displayName}: debug logging switched off after an hour"
}

def initialize() {
    try { sendEvent(name: "uid", value: getDataValue('uid') ?: deviceNetworkId) } catch (Throwable t) { log.debug "sendEvent(uid) failed: ${t.message}" }
    try { sendEvent(name: "lanIp", value: getDataValue('ip') ?: '') } catch (Throwable t) { log.debug "sendEvent(lanIp) failed: ${t.message}" }
    try { sendEvent(name: "hostFirmware", value: getDataValue('hostFirmware') ?: '') } catch (Throwable t) { log.debug "sendEvent(hostFirmware) failed: ${t.message}" }
    try { sendEvent(name: "hostFirmwareBuild", value: getDataValue('hostFirmwareBuild') ?: '') } catch (Throwable t) { log.debug "sendEvent(hostFirmwareBuild) failed: ${t.message}" }
    try { if (getDataValue('rssi')) sendEvent(name: "rssi", value: getDataValue('rssi'), unit: "dBm") } catch (Throwable t) { log.debug "sendEvent(rssi) failed: ${t.message}" }
    initialiseGoogleSafeState()
    try { refresh() } catch (Throwable t) { log.debug "refresh(...) failed: ${t.message}" }
}

private void initialiseGoogleSafeState() {
    try { if (device.currentValue("switch") == null) sendEvent(name: "switch", value: "off", displayed: false) } catch (Throwable t) { log.debug "sendEvent(switch) failed: ${t.message}" }
    try { if (device.currentValue("level") == null) sendEvent(name: "level", value: 100, unit: "%", displayed: false) } catch (Throwable t) { log.debug "sendEvent(level) failed: ${t.message}" }
    try { if (device.currentValue("colorTemperature") == null) sendEvent(name: "colorTemperature", value: 3500, unit: "K", displayed: false) } catch (Throwable t) { log.debug "sendEvent(colorTemperature) failed: ${t.message}" }
}
def poll() { refresh() }
def refresh() { if (debugLogging) log.debug "${device.displayName}: refresh()"; if (!requireParent()) return; parent.childRefresh(device) }
def on() { if (debugLogging) log.debug "${device.displayName}: on()"; fastPower("on") }
def off() { if (debugLogging) log.debug "${device.displayName}: off()"; fastPower("off") }
def applyDefault() {
    if (debugLogging) log.debug "${device.displayName}: applyDefault()"
    setLevel(defaultLevel == null ? 75 : defaultLevel, 0)
    setColorTemperature(defaultColorTemperature ?: 3000)
}

private Boolean requireParent() {
    if (parent) return true
    log.warn "No parent app; ${device.displayName} is orphaned and cannot be controlled"
    return false
}

private String lifxIp() {
    try { return (device.getDataValue('ip') ?: '').toString().trim() } catch (Throwable t) { log.debug "lifxIp() failed: ${t.message}"; return '' }
}

private Integer lifxPort() {
    try { return ((device.getDataValue('port') ?: '56700') as String).toInteger() } catch (Throwable t) { log.debug "lifxPort() failed: ${t.message}"; return 56700 }
}

private void fastPower(String value) {
    String ip = lifxIp()
    if (!ip) {
        if (debugLogging) log.debug "${device.displayName}: no IP stored, asking the app to send ${value}"
        try { parent.childOnOffFallback(device, value) } catch (Throwable t) { log.warn "No LIFX IP stored for ${device.displayName}; cannot send fast ${value}: ${t.message}" }
        return
    }
    Integer power = (value == 'on') ? 65535 : 0

    // Builds the zero-target/tagged SET_POWER packet inside the child driver itself, removing
    // one parent-app round-trip per child command when Hubitat Rule Machine invokes a group of
    // individual child devices sequentially.
    String packet = fastSetPowerPacketHex(power, 0)

    sendHubCommand(new hubitat.device.HubAction(
        packet,
        hubitat.device.Protocol.LAN,
        [
            type: hubitat.device.HubAction.Type.LAN_TYPE_UDPCLIENT,
            destinationAddress: "${ip}:${lifxPort()}",
            encoding: hubitat.device.HubAction.Encoding.HEX_STRING,
            ignoreWarning: true,
            parseWarning: false,
            ignoreResponse: true,
            timeout: 1
        ]
    ))
    // SetLightPower (117) does not change brightness on the bulb, so `level` is left untouched here.
    // The packet above is always sent. Only a real change of the switch value is recorded and
    // passed to the app: a light already showing this value sends no event and does not wake the
    // app at all (before 1.6.13 every on/off made the app recount the Master Switch).
    String switchBefore = null
    try { switchBefore = device.currentValue("switch")?.toString() } catch (Throwable t) { log.debug "currentValue(switch) failed: ${t.message}" }
    if (switchBefore == value) {
        if (debugLogging) log.debug "${device.displayName}: sent ${value} to ${ip}; already ${value}, nothing to update"
        return
    }
    try { sendEvent(name: "switch", value: value, displayed: false) } catch (Throwable t) { log.debug "sendEvent(switch) failed: ${t.message}" }
    // Fast path bypasses the parent app entirely for speed, so it must separately trigger Master
    // Switch reconciliation - childOn()/childOff() in the app do this, but this path never calls them.
    if (debugLogging) log.debug "${device.displayName}: sent ${value} to ${ip}, switch ${switchBefore} -> ${value}, asking the app to update the Master Switch"
    try { parent.requestMasterStateReconciliation([dni: device.deviceNetworkId, switch: value]) } catch (Throwable t) { log.debug "requestMasterStateReconciliation() failed: ${t.message}" }
}

private String fastSetPowerPacketHex(Integer power, Integer durationMs = 0) {
    List<Integer> payload = u16le(power ?: 0) + u32le(durationMs ?: 0)
    return buildZeroTargetTaggedPacket(117, payload)
}

// Known accepted limitation: tagged=1 with a zero target is protocol-
// non-conformant (tagged semantically means broadcast/all-devices) - this relies on IP-level UDP
// unicast addressing alone to reach the right device. Works reliably in extensive live testing
// with zero observed cross-device bleed. Deliberately not fixed - a real fix exists (the device's
// own controlUid data value) but this is the most heavily live-tested path in the app for a
// currently-theoretical risk.
private String buildZeroTargetTaggedPacket(Integer messageType, List<Integer> payload = []) {
    Integer size = 36 + (payload?.size() ?: 0)
    List<Integer> bytes = []
    bytes += u16le(size)
    Integer flags = 0x0400 | 0x1000 | 0x2000   // protocol 1024, addressable, tagged
    bytes += u16le(flags)
    bytes += u32le(0x47544842)                 // source GT HB
    bytes += [0,0,0,0,0,0,0,0]                 // zero target for tagged IP-directed send
    bytes += [0,0,0,0,0,0]
    bytes += [0]                               // no ACK, no response required
    bytes += [nextSequence()]
    bytes += [0,0,0,0,0,0,0,0]
    bytes += u16le(messageType ?: 117)
    bytes += [0,0]
    if (payload) bytes += payload
    return bytesToHex(bytes)
}

private Integer nextSequence() {
    try {
        Integer seq = ((state.fastSequence ?: 0) as Integer)
        seq = (seq + 1) & 0xFF
        state.fastSequence = seq
        return seq
    } catch (Throwable t) {
        log.debug "nextSequence() failed: ${t.message}"
        return 1
    }
}

private List<Integer> u16le(Integer value) {
    Integer v = value ?: 0
    return [v & 0xFF, (v >> 8) & 0xFF]
}

private List<Integer> u32le(Integer value) {
    Long v = (value ?: 0) as Long
    return [(v & 0xFF) as Integer, ((v >> 8) & 0xFF) as Integer, ((v >> 16) & 0xFF) as Integer, ((v >> 24) & 0xFF) as Integer]
}

private String bytesToHex(List<Integer> bytes) {
    return (bytes ?: []).collect { String.format('%02X', (it ?: 0) & 0xFF) }.join('')
}

def setLevel(value, duration = 0) { if (debugLogging) log.debug "${device.displayName}: setLevel(${value}, ${duration})"; if (!requireParent()) return; parent.childSetLevel(device, value, duration) }
def setColorTemperature(value, level = null, duration = 0) { if (debugLogging) log.debug "${device.displayName}: setColorTemperature(${value}, ${level}, ${duration})"; if (!requireParent()) return; parent.childSetColorTemperature(device, value, level, duration) }
