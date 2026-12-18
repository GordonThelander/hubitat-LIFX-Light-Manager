/*
 * LIFX Master Switch
 * Namespace: Hubitat Integrations
 * Version: 1.5.5
 * Parent app: LIFX Light Manager 1.6.0+
 *
 * Purpose:
 * - Aggregate master switch used for fast whole-fleet LAN control.
 * - Commands delegate to the parent app, which sends rapid whole-group UDP bursts.
 * - Exposes Switch, Light, SwitchLevel, ColorControl and ColorTemperature, so Google Home,
 *   Rule Machine and Dashboard all see it as a full colour light. Non-colour-capable member
 *   bulbs are unaffected by colour commands - the parent app only sends hue/saturation data to
 *   bulbs that actually support it, so they simply receive the requested brightness/kelvin.
 */
metadata {
    definition(name: "LIFX Master Switch", namespace: "Hubitat Integrations", author: "Gordon Thelander") {
        capability "Actuator"
        capability "Switch"
        capability "Light"
        capability "SwitchLevel"
        capability "ColorControl"
        capability "ColorTemperature"
        capability "ColorMode"
        capability "Refresh"
        capability "Polling"
        capability "Initialize"
        attribute "level", "number"
        attribute "memberCount", "number"
        attribute "onMemberCount", "number"
        command "applyDefault"
        command "setMasterColorTemperature", [[name: "Colour temperature", type: "NUMBER"]]
        // Rule Machine's Custom Action has no ENUM/dropdown support for custom command
        // parameters (confirmed live) - only string/number/decimal are offered, so these are
        // typed by hand. Valid names: Soft White, White, Daylight, Warm White, Red, Orange,
        // Yellow, Green, Blue, Purple, Pink (case-insensitive; unrecognised falls back to White).
        command "breathe", [[name: "Base colour*", type: "STRING"], [name: "Target colour*", type: "STRING"], [name: "Speed (seconds, optional, default 3.5)", type: "STRING"], [name: "Base brightness % (optional, default 100)", type: "STRING"], [name: "Target brightness % (optional, default 100)", type: "STRING"]]
        command "pulse", [[name: "Base colour*", type: "STRING"], [name: "Target colour*", type: "STRING"], [name: "Speed (seconds, optional, default 0.8)", type: "STRING"], [name: "Base brightness % (optional, default 100)", type: "STRING"], [name: "Target brightness % (optional, default 100)", type: "STRING"]]
    }
    preferences {
        input "defaultColorTemperature", "number", title: "Default colour temperature for Master Switch", defaultValue: 3000, range: "1500..9000", required: true
        input "defaultCtLevel", "number", title: "Default level (used by Apply Default, and shown before the device has any real state)", defaultValue: 75, range: "0..100", required: true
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
    try { if (device.currentValue("level") == null) sendEvent(name: "level", value: (defaultCtLevel == null ? 75 : defaultCtLevel) as Integer, unit: "%") } catch (Throwable t) { log.debug "sendEvent(level) failed: ${t.message}" }
    try { if (device.currentValue("switch") == null) sendEvent(name: "switch", value: "off") } catch (Throwable t) { log.debug "sendEvent(switch) failed: ${t.message}" }
    try { refresh() } catch (Throwable t) { log.debug "refresh(...) failed: ${t.message}" }
}
def poll() { refresh() }
def refresh() { if (debugLogging) log.debug "${device.displayName}: refresh()"; if (!requireParent()) return; parent.groupChildRefresh(device) }
def on() { if (debugLogging) log.debug "${device.displayName}: on()"; if (!requireParent()) return; parent.groupChildOn(device) }
def off() { if (debugLogging) log.debug "${device.displayName}: off()"; if (!requireParent()) return; parent.groupChildOff(device) }
def setLevel(value, duration = 0) {
    if (debugLogging) log.debug "${device.displayName}: setLevel(${value}, ${duration})"
    if (!requireParent()) return
    parent.groupChildSetLevel(device, value, duration)
}

private Boolean requireParent() {
    if (parent) return true
    log.warn "No parent app; ${device.displayName} is orphaned and cannot be controlled"
    return false
}

def setColor(Map colorMap) {
    if (debugLogging) log.debug "${device.displayName}: setColor(${colorMap})"
    if (!requireParent()) return
    Map cmap = colorMap ?: [:]
    parent.groupChildSetColor(device, cmap, cmap.duration ?: 0)
}

def setHue(value) {
    if (debugLogging) log.debug "${device.displayName}: setHue(${value})"
    if (!requireParent()) return
    parent.groupChildSetHue(device, value)
}

def setSaturation(value) {
    if (debugLogging) log.debug "${device.displayName}: setSaturation(${value})"
    if (!requireParent()) return
    parent.groupChildSetSaturation(device, value)
}

// Signature matches the standard ColorTemperature capability (colortemperature, level,
// transitionTime) so Rule Machine's own UI lines up correctly. The "level" argument is
// intentionally ignored - it's an independent setting controlled via setLevel(), preserved
// as-is by colour/temperature changes rather than accepted alongside them.
def setColorTemperature(temperature, level = null, transitionTime = null) {
    if (debugLogging) log.debug "${device.displayName}: setColorTemperature(${temperature}, ${level}, ${transitionTime})"
    if (!requireParent()) return
    parent.groupChildSetColorTemperature(device, temperature ?: (defaultColorTemperature ?: 3000), transitionTime ?: 0)
}

def setMasterColorTemperature(temperature) {
    if (debugLogging) log.debug "${device.displayName}: setMasterColorTemperature(${temperature})"
    setColorTemperature(temperature ?: (defaultColorTemperature ?: 3000))
}

def applyDefault() {
    if (debugLogging) log.debug "${device.displayName}: applyDefault()"
    setLevel(defaultCtLevel == null ? 75 : defaultCtLevel, 0)
    setColorTemperature(defaultColorTemperature ?: 3000)
}

def breathe(baseColour, targetColour, speedSeconds = null, baseBrightness = null, targetBrightness = null) {
    if (debugLogging) log.debug "${device.displayName}: breathe(${baseColour}, ${targetColour}, ${speedSeconds}, ${baseBrightness}, ${targetBrightness})"
    if (!requireParent()) return
    parent.groupChildBreathe(device, baseColour, targetColour, speedSeconds, baseBrightness, targetBrightness)
}

def pulse(baseColour, targetColour, speedSeconds = null, baseBrightness = null, targetBrightness = null) {
    if (debugLogging) log.debug "${device.displayName}: pulse(${baseColour}, ${targetColour}, ${speedSeconds}, ${baseBrightness}, ${targetBrightness})"
    if (!requireParent()) return
    parent.groupChildPulse(device, baseColour, targetColour, speedSeconds, baseBrightness, targetBrightness)
}
