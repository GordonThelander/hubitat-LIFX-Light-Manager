/*
 * LIFX Light Manager
 * Namespace: Hubitat Integrations
 * Version: 1.6.14
 *
 * 1.6.14 - the lights' on/off, brightness and colour follow changes made outside Hubitat (the LIFX
 *   app, Google, a LIFX schedule), read from the LIFX Cloud once a minute:
 * - One asynchronous request to the LIFX Cloud's list of lights each minute, with the Personal Access
 *   Token already used for Discovery. It replaces nothing: timed LAN status polling stays as it was.
 * - Only a light whose state differs from Hubitat's gets an event, so a quiet minute writes nothing.
 * - A light that changed in Hubitat in the last 45 seconds is left alone for that minute, so the
 *   cloud's view of a command still on its way never undoes the command.
 * - On by default when a token is set; it can be switched off on the app's page.
 * - A minute in which the cloud reports nothing new reads no device: the cloud's last answer for
 *   each light is kept in memory, and which light is which is worked out once an hour.
 *
 * 1.6.13 - background Discovery no longer runs at the moment the hub restarts, and recovers if it
 *   is interrupted; a trace logging switch for troubleshooting; the lights' debug logging works:
 * - Background maintenance now runs Discovery at 03:40, the WiFi check at 03:55 and the firmware
 *   check at 04:15, clear of 04:45-05:20. Discovery used to start at 05:00, the minute many hubs
 *   restart; the restart dropped its pending steps and it stayed "validating" until the next run.
 *   Upgraded installs move to the new times by themselves on the first scheduled job or page view
 *   after the upgrade (a job that fires at its old 05:00 or 05:15 time skips that one run).
 * - A Discovery that is still marked running when the hub starts, or that started more than
 *   10 minutes ago, is reset to idle (saved lights, child devices and settings are kept). Checked
 *   on hub start (one systemStart subscription, once a day), on the main page and when a new
 *   Discovery starts.
 * - Advanced > Troubleshooting: "Enable trace logging" writes one debug line per app execution
 *   (scheduled steps, light commands, LAN responses, page views) with the discovery state. It
 *   switches itself off an hour after it is turned on. Off, each entry point costs one settings check.
 * - A light switching no longer makes the app re-check every light. The drivers still send every
 *   packet, but tell the app only when a light's switch value actually changed (and which light).
 *   The Master Switch keeps its member list in state, rebuilt only when membership can change
 *   (lights created or updated, discovery finishing, the saved table changing, the Master Switch's
 *   own refresh, Done, a member deleted); each update recounts the members' own switch values,
 *   about 130 app method calls per light command down to a few. Master Switch commands work out
 *   each light's capabilities once per command and look each light up once.
 *
 * 1.6.12 - much lighter on the hub when lights are switched:
 * - A light command no longer re-reads every light. Keeping the Master Switch's on/off and member
 *   counts in step used to rebuild the whole fleet twice per command (each light looked up in the
 *   saved device table, sorted, then counted again); it is now one pass over the lights' cached
 *   on/off values, run once per burst of commands, and only when a light actually changed state.
 *   The Master Switch is sent switch/memberCount/onMemberCount only when a value changes.
 * - One saved-table read per execution, not one per light, with lookups indexed instead of scanned.
 * - Nothing sleeps in a rule's or dashboard's command any more: refresh no longer pauses, its
 *   infrared query is scheduled, and colour/level commands no longer ask the bulb for an ACK that
 *   nothing read (each ACK was another app execution) or hold a socket 4 s for it.
 * - Responses the app does not act on (ACKs) are dropped before any lookup.
 * - The packet sequence counter and the reconciliation token are no longer kept in state, so a
 *   light command no longer writes the app's whole state back.
 * - Lights still get the power-on packet on every level/colour/CT command, as in 1.6.11.
 *
 * 1.6.11 - always send the power-on packet with level, colour and colour-temperature commands,
 *   whatever Hubitat's cached switch value says.
 *
 * 1.6.10 - background Discovery load reduction:
 * - Automatic background Discovery now runs once daily at 05:00 instead of hourly. Live hub
 *   diagnostics showed repeated pending-HubAction warnings during hourly runs, including a peak
 *   of 29 pending commands. Manual Discovery remains available whenever a new light or IP change
 *   needs to be detected sooner. Firmware and WiFi checks remain daily at 04:15 and 05:15.
 *
 * 1.6.9 - external code review follow-up and discovery UX improvements:
 * - Nine correctness fixes from an independent code review: a configured default level/colour
 *   temperature of exactly 0 no longer silently reverts to 75%/3000K when Off cancels a running
 *   effect; Breathe/Pulse fading in from off now actually powers the bulb on, and the switch
 *   attribute stays accurate for a bulb that was already on; the Master Switch's aggregate state
 *   stays in sync when a child is deleted or when an individual bulb is refreshed/polled, not just
 *   on an explicit power command; an unrecognised LIFX product ID now falls back to the
 *   conservative White Mono driver instead of being misclassified as full colour+CT; "Clear saved
 *   discovery data" now fully resets pending firmware/WiFi check state instead of leaving stale
 *   results and timers behind; the LIFX-advertised UDP service port is now actually used instead
 *   of always assuming 56700; WiFi signal readings are now correctly classified as dBm, an
 *   alternate quality-band encoding some LIFX generations use, or "no signal", instead of always
 *   being labelled dBm; a device removed from LIFX Cloud is now reconciled out of the expected/
 *   discovered device counts instead of being counted indefinitely.
 * - New: an optional manual subnet-prefix override for networks larger than a /24 or on a
 *   different VLAN, since Hubitat doesn't expose the hub's actual subnet mask for auto-detection -
 *   a friendly example and a visible validation error guide correct entry.
 * - Background maintenance: firmware and WiFi signal checks now run once a day instead of every
 *   hour, since they change far less often than Discovery does; Discovery itself stays hourly.
 * - Discovery now shows live progress - the current phase and an estimated percent/step complete -
 *   directly on the main page while a scan is running, not just under Advanced.
 *
 * Full version history: see git log and the README.
 *
 * Purpose:
 * - Save only the curated child-driver preparation table between app launches
 * - Run LIFX Cloud discovery and LAN IP discovery as separate actions
 * - Cloud discovery updates the saved device table with labels, groups, products and capabilities
 * - LAN discovery updates the saved device table with local IPs by matching UID, including adjacent UID matching
 * - Source Cloud/LAN tables are runtime diagnostics only
 * - First four table columns aligned: UID, Label, IP address, Last seen
 * - LAN-only discovery can populate the saved device table when Cloud is unavailable
 * - Simplified normal UI: token field, Discovery button, device table, Clear saved discovery data button
 * - Cloud and LAN discovery run sequentially from one Discovery button
 * - Cloud/LAN diagnostic tables are hidden behind an Advanced button
 * - Child device creation uses saved per-device checkboxes, editable prefix, corrected driver assignment, LAN UID for child DNI, and protocol target UID for control
 * - Child device creation enables lightweight LAN on/off polling at a 2-minute default interval
 *
 */

import groovy.transform.Field

definition(
    name: "LIFX Light Manager",
    namespace: "Hubitat Integrations",
    author: "Gordon Thelander",
    description: "Maintains a saved LIFX device table from Cloud data and updates LAN IPs separately by UID matching.",
    category: "Convenience",
    menu: "Integrations",
    iconUrl: "https://raw.githubusercontent.com/hubitat/HubitatPublic/master/resources/icons/blank.png",
    iconX2Url: "https://raw.githubusercontent.com/hubitat/HubitatPublic/master/resources/icons/blank.png",
    singleInstance: true,
    installOnOpen: true
)

preferences {
    page(name: "mainPage", title: "LIFX Light Manager", install: true, uninstall: true)
}

// ---------------- Constants ----------------

// Shown as the main page's subtitle (see mainPage()) so the running app's version is visible
// without opening the code editor. Bump alongside the header comment above on every release.
@Field static final String APP_VERSION = "1.6.14"

@Field static final Integer LIFX_PORT = 56700

@Field static final Map LIFX_MSG = [
    GET_SERVICE: 2, STATE_SERVICE: 3, GET_VERSION: 32, STATE_VERSION: 33,
    GET_HOST_FIRMWARE: 14, STATE_HOST_FIRMWARE: 15,
    GET_WIFI_INFO: 16, STATE_WIFI_INFO: 17,
    GET_GROUP: 51, STATE_GROUP: 53, GET_LOCATION: 48, STATE_LOCATION: 50,
    GET_LABEL: 23, STATE_LABEL: 25, ACK: 45,
    LIGHT_GET: 101, LIGHT_SET_COLOR: 102, LIGHT_SET_WAVEFORM: 103, LIGHT_STATE: 107,
    LIGHT_GET_POWER: 116, LIGHT_SET_POWER: 117, LIGHT_STATE_POWER: 118,
    LIGHT_GET_INFRARED: 120, LIGHT_STATE_INFRARED: 121, LIGHT_SET_INFRARED: 122
].asImmutable()

// Breathe/Pulse waveform shapes (LIFX LAN protocol SetWaveform "waveform" byte).
@Field static final Integer WAVEFORM_SINE = 1
@Field static final Integer WAVEFORM_PULSE = 4
// No true "run forever" value exists in the protocol - a very large cycle count is used instead,
// since these effects are only ever expected to be stopped by a later rule action (a plain
// setColor/on/off), not by naturally exhausting their cycle count.
@Field static final Float WAVEFORM_INDEFINITE_CYCLES = 1000000.0f
// Default periods, used when the optional speed parameter is left blank. Rule Machine's Custom
// Action has no way to pass a plain literal NUMBER to a custom command - its only mechanism for a
// NUMBER parameter ("Meter") re-invokes the command repeatedly at that interval instead of
// calling it once with that value, which breaks Breathe's continuous fade (each re-invocation
// snaps back to the base colour and restarts it). STRING parameters don't have this problem
// (confirmed live), so the speed override is typed as a plain number of seconds in a STRING field.
@Field static final Integer BREATHE_PERIOD_MS = 3500
@Field static final Integer PULSE_PERIOD_MS = 800

// A running Breathe/Pulse waveform survives a plain LIFX power cycle - only a real SET_COLOR
// command cancels it (confirmed live). Off checks the "effectActive" data value set by
// runColorEffect() and, only when set, sends a sane default colour/level (cancelling the waveform)
// before the power-off packet, so the bulb comes back to a normal state next time it's turned on
// instead of silently resuming the effect. A plain Off on a device with no active effect is
// completely unaffected by this - it stays exactly as before, colour/level untouched. Each colour-
// capable device now has its own configurable "Default level"/"Default colour temperature"
// preferences (see deviceDefaultLevel()/deviceDefaultKelvin()) - these constants are only the
// fallback used when a device's own preference isn't available (e.g. not yet set on an older device).
@Field static final Integer EFFECT_RESET_LEVEL = 75
@Field static final Integer EFFECT_RESET_KELVIN = 3000

// Named colour presets for Breathe/Pulse base/target colours, passed as plain ENUM command
// parameters (each rule picks its own pair directly) rather than read from a shared device -
// ENUM/String parameters don't have the NUMBER "Meter" problem above, so this is a reliable,
// per-rule-configurable Custom Action input instead of a global setting. Names and values match
// Rule Machine's own "Set Color" preset list. [hue100, saturation100, kelvin] - kelvin only
// matters when saturation is 0.
@Field static final Map<String, List<Integer>> NAMED_COLORS = [
    "Soft White": [0, 0, 2700],
    "White": [0, 0, 4000],
    "Daylight": [0, 0, 6500],
    "Warm White": [0, 0, 2200],
    "Red": [0, 100, 3500],
    "Orange": [8, 100, 3500],
    "Yellow": [17, 100, 3500],
    "Green": [33, 100, 3500],
    "Blue": [67, 100, 3500],
    "Purple": [75, 100, 3500],
    "Pink": [83, 50, 3500]
].asImmutable()

@Field static final Integer LIFX_FULL_ON = 65535
@Field static final Integer LIFX_FULL_OFF = 0

// Validation probes used to fire as an unpaced burst (one sendHubCommand per known device, back
// to back) - the same packet-burst pattern that caused the discovery sweep's "pending hub
// commands" backlog earlier, just at validation-probe scale. With a fleet of a dozen-plus devices
// this could delay some probes/responses past the window below, wrongly wiping a reachable
// device's LAN data as "unconfirmed". Pacing the sends and widening the window fixes both the
// cause and gives slower responses more room.
//
// Live-hub testing against a 13-device fleet showed the resulting 4.5s total budget
// (RESEND_DELAY + FINISH_DELAY) still wasn't enough - roughly half the fleet was wrongly wiped
// as unconfirmed in a single run despite every device being genuinely reachable. Widened further
// to an 8s total budget.
// Everything from startValidationProbe() through the cloud fetch and (if no known IPs exist yet)
// straight into the first broadcast pulse runs synchronously within the same request as the
// Discovery button click - Hubitat only actually pauses for real async scheduling at
// runInMillis()/runInSeconds() calls. Without this deferral, a first-ever run with nothing to
// validate would already be several steps in by the time the page ever renders, so the discovery
// step/percent text would never show its true starting point at all.
@Field static final Integer DISCOVERY_START_RENDER_DELAY_MS = 100
@Field static final Integer VALIDATION_PROBE_PACE_MS = 30
@Field static final Integer VALIDATION_RESEND_DELAY_MS = 3000
@Field static final Integer VALIDATION_FINISH_DELAY_MS = 5000
@Field static final Integer BROADCAST_PULSE_START_DELAY_MS = 50
@Field static final Integer BROADCAST_PULSE_INTERVAL_MS = 3000
@Field static final Integer SWEEP_BATCH_START_DELAY_MS = 20
@Field static final Integer SWEEP_BATCH_INTERVAL_MS = 300
@Field static final Integer SWEEP_PAUSE_FAST_MS = 150
@Field static final Integer SWEEP_PAUSE_SLOW_MS = 250
@Field static final Integer SWEEP_BATCH_SIZE = 2
@Field static final Long BROADCAST_DURATION_MS = 45000L
// The initial broadcast is the only phase that can discover a device with no cloud presence at all,
// so it must not exit the instant every cloud-known device has answered - a LAN-only device that
// simply responds a beat slower than the rest of the fleet would otherwise never get a chance. This
// guarantees a minimum listening window (pulses * BROADCAST_PULSE_INTERVAL_MS ~= 9s) on every run,
// well short of the full 45s bound, so the common "nothing new" case still finishes quickly.
@Field static final Integer MIN_INITIAL_BROADCAST_PULSES = 3
// A legitimate full run (validation + both broadcasts + fast/retry x2/slow sweeps at current
// pacing) can take up to ~423s worst case, so this stays comfortably above that rather than
// risking a second Discovery click superseding a run that's still legitimately working.
@Field static final Long STALE_RUN_THRESHOLD_MS = 600000L
@Field static final Long RECENT_REMOVAL_WINDOW_MS = 30000L
@Field static final Integer FIRMWARE_RESEND_DELAY_MS = 2500
@Field static final Integer WIFI_CHECK_RESEND_DELAY_MS = 2500
@Field static final Integer MASTER_RECONCILE_DEBOUNCE_MS = 500
@Field static final String MASTER_SWITCH_DNI = "lifx-master-switch"
// Delay before a refresh's infrared query follows its LightState query, scheduled rather than
// slept so the command that asked for the refresh returns at once.
@Field static final Integer REFRESH_INFRARED_DELAY_MS = 150

// Per-execution caches. A non-static @Field is a field of the script instance, and Hubitat builds
// a new script instance for every execution, so these start empty each time and never carry a
// stale value from one execution into the next. They exist so one execution reads the saved
// device table (atomicState.curatedRows, the bulk of this app's state) at most once, and builds
// the Master Switch's control rows at most once, however many lights it touches.
@Field Map curatedRowsThisRun = null
@Field Map curatedIndexThisRun = null
@Field List<Map> bulkRowsThisRun = null
// The installed child for each control row, keyed by DNI, collected while bulkControlRows() walks
// the children, so a Master Switch command does not look each light up again per pass.
@Field Map bulkChildrenThisRun = null
@Field Integer sequenceThisRun = null

// The full worst-case discovery chain: validating, cloud/starting-lan, initial broadcast, fast
// sweep, second broadcast, retry sweep pass 1, retry sweep pass 2, slow sweep - see
// discoveryStepIndex(). Most runs finish early via allExpectedFound() well before step 8; this
// is the denominator for the "step Y of Z" progress text, not a claim every run visits all 8.
@Field static final Integer DISCOVERY_STEP_COUNT = 8

@Field static final Integer PERCENT_MIN = 0
@Field static final Integer PERCENT_MAX = 100

// Named so discovery can cancel only its own scheduled callbacks (see cancelDiscoveryJobs()),
// instead of a bare unschedule() that also wipes out unrelated jobs like status polling and the
// firmware-check resend.
@Field static final List<String> DISCOVERY_SCHEDULED_JOBS = [
    "resendValidationProbe", "finishValidationProbe", "broadcastPulse", "processSweepBatch"
].asImmutable()

// Background maintenance jobs run once daily. Discovery, WiFi and firmware are staggered at
// 03:40, 03:55 and 04:15 rather than firing together, since discovery alone can legitimately take
// several minutes worst-case (see STALE_RUN_THRESHOLD_MS above). Starting another check during
// discovery would add to the same outbound command budget discovery is already using.
//
// 1.6.13: none of them may run between 04:45 and 05:20. Hubitat hubs are commonly set to restart
// themselves around 05:00, and a restart drops pending runInMillis() steps. Discovery used to start
// at 05:00 exactly; its chain of runInMillis() steps was lost in the restart and the app stayed
// "validating" until the next run. The WiFi check (05:15) moved out of the window too.
@Field static final List<String> BACKGROUND_MAINTENANCE_JOBS = [
    "scheduledBackgroundDiscovery", "scheduledBackgroundFirmwareCheck", "scheduledBackgroundWifiCheck"
].asImmutable()
@Field static final String DISCOVERY_CRON = "0 40 3 * * ?"
@Field static final String WIFI_CHECK_CRON = "0 55 3 * * ?"
@Field static final String FIRMWARE_CHECK_CRON = "0 15 4 * * ?"

// Saving new app code does not run updated(), so an upgraded install keeps the cron times and
// subscriptions its old code set up. Each scheduled entry point (and the main page) compares this
// marker with the one stored in state and, when it differs, re-applies the schedules and the
// hub-restart subscription once (see ensureCurrentSchedules()). Change it whenever the schedules
// or subscriptions change; leave it alone for releases that do not touch them.
@Field static final String SCHEDULE_LAYOUT = "1.6.14"

// Trace logging switches itself off this long after it is turned on.
@Field static final Integer TRACE_LOGGING_SECONDS = 3600

// ---------------- Hubitat lifecycle ----------------

def installed() {
    if (settings?.traceLogging) log.debug "TRACE installed ${traceState()}"
    initialiseState()
}
def updated() {
    if (settings?.traceLogging) log.debug "TRACE updated ${traceState()}"
    initialiseState()
    // Advanced starts hidden on every visit, not just first install - updated() runs before
    // appButtonHandler() for the same click, so if this click was the Advanced button itself,
    // toggleAdvanced() still correctly shows it for this render; any other click leaves it hidden.
    atomicState.showAdvanced = false
    handleDiscoveryButtonFallback()
    configureStatusPolling(false)
    applyCurrentSchedules()
    configureTraceLoggingExpiry()
    invalidateMasterMembers()
}
def uninstalled() {
    if (settings?.traceLogging) log.debug "TRACE uninstalled ${traceState()}"
    unschedule()
}

// ---------------- Schedules after an upgrade, hub restarts and trace logging ----------------

// Re-applies the background maintenance schedules and the hub-restart subscription, and records
// that this install now runs the current layout.
void applyCurrentSchedules() {
    configureBackgroundMaintenance(false)
    configureCloudStatus()
    subscribeToHubRestart()
    state.scheduleLayout = SCHEDULE_LAYOUT
}

// Called at the top of every scheduled maintenance job, the status poll and the main page. Normally
// one comparison against state that the execution has already loaded, so it costs nothing. Only the
// first run after an upgrade differs: it re-applies the schedules once and returns true, so a job
// that fired at its old time (inside the hub's restart window) can skip that run.
Boolean ensureCurrentSchedules() {
    if (state.scheduleLayout == SCHEDULE_LAYOUT) return false
    log.info "LIFX Light Manager ${APP_VERSION}: applying the current background schedule after an upgrade"
    applyCurrentSchedules()
    return true
}

// One subscription, fired once each time the hub starts (normally once a day). This app has no
// other subscriptions, so the bare unsubscribe() only stops a duplicate of this one.
void subscribeToHubRestart() {
    try {
        unsubscribe()
        subscribe(location, "systemStart", "hubRestartHandler")
    } catch (Throwable t) { log.warn "Could not subscribe to hub restarts: ${t.message}" }
}

// Runs once per hub start. Reads the discovery status and, if trace logging is on, its expiry time.
@SuppressWarnings("unused")
void hubRestartHandler(evt) {
    if (settings?.traceLogging) log.debug "TRACE hubRestartHandler ${traceState()}"
    ensureCurrentSchedules()
    // A restart drops every pending runInMillis() step, so a discovery that was running when the hub
    // went down can never move on, however recently it started.
    recoverAbandonedDiscovery("the hub restarted", true)
    // The trace logging off-timer is a runIn() and may be lost the same way.
    if (settings?.traceLogging) {
        Long expiresAt = (state.traceExpiresAt ?: 0L) as Long
        if (!expiresAt || now() >= expiresAt) {
            traceLoggingOff()
        } else {
            runIn(Math.max(1L, (expiresAt - now()).intdiv(1000L) as Long) as Integer, "traceLoggingOff")
        }
    }
}

// A discovery is abandoned when its status still says running but nothing will move it on: the
// hub restarted (force), or it started more than STALE_RUN_THRESHOLD_MS (10 minutes) ago, well past
// the longest real run. Puts discovery back to idle the way stopLocator() does: its own timers are
// cancelled and the saved device table, child devices and settings are left as they are; the next
// Discovery re-checks every light. Returns true when it reset something.
Boolean recoverAbandonedDiscovery(String reason, Boolean force = false) {
    if (!isDiscoveryRunning()) return false
    if (!force && !isDiscoveryRunStale()) return false
    log.warn "Discovery run ${atomicState.discoveryRunId ?: 0} was interrupted (${reason}) while '${atomicState.status}'; reset to idle"
    cancelDiscoveryJobs()
    state.sweepQueue = []
    updateMatchStats()
    atomicState.status = "idle"
    atomicState.phase = "Idle - the last Discovery was interrupted (${reason}) and was reset"
    atomicState.curatedReady = true
    configureStatusPolling(false)
    return true
}

// Starts the one-hour off-timer when trace logging is turned on, and clears it when it is turned
// off. updated() also runs for other submissions, so a timer already running is left alone rather
// than pushed back an hour each time.
void configureTraceLoggingExpiry() {
    if (settings?.traceLogging) {
        Long expiresAt = (state.traceExpiresAt ?: 0L) as Long
        if (!expiresAt || now() >= expiresAt) {
            state.traceExpiresAt = now() + (TRACE_LOGGING_SECONDS * 1000L)
            runIn(TRACE_LOGGING_SECONDS, "traceLoggingOff")
            log.info "Trace logging on for the next hour"
        }
    } else if (state.traceExpiresAt != null) {
        state.remove("traceExpiresAt")
        try { unschedule("traceLoggingOff") } catch (Throwable t) { log.debug "unschedule(traceLoggingOff) failed: ${t.message}" }
    }
}

@SuppressWarnings("unused")
void traceLoggingOff() {
    app.updateSetting("traceLogging", [value: "false", type: "bool"])
    state.remove("traceExpiresAt")
    log.info "Trace logging expired after an hour and has been switched off"
}

// The discovery state each trace line carries. Only ever called from inside an
// "if (settings?.traceLogging)" guard, so none of these reads happen while tracing is off.
String traceState() {
    String ph = (atomicState.phase ?: "").toString()
    if (ph.length() > 30) ph = ph.substring(0, 30)
    return "run=${atomicState.discoveryRunId ?: 0} st=${atomicState.status} ph='${ph}' q=${(state.sweepQueue ?: []).size()}"
}

def appButtonHandler(String btn) {
    if (settings?.traceLogging) log.debug "TRACE appButtonHandler btn=${btn} ${traceState()}"
    if (btn == "discoverBtn") startCombinedDiscovery()
    if (btn == "createSelectedChildrenBtn") createOrUpdateSelectedChildDevicesFromCurated()
    if (btn == "createAllChildrenBtn") createOrUpdateAllChildDevicesFromCurated()
    if (btn == "renameDiscoveredLightsBtn") renameDiscoveredLightsFromSettings()
    if (btn == "applyStatusPollingBtn") configureStatusPolling()
    if (btn == "pollStatusNowBtn") pollManagedChildSwitchStatus()
    if (btn == "applyCloudStatusBtn") configureCloudStatus()
    if (btn == "pollCloudStatusNowBtn") pollCloudStatus()
    if (btn == "checkFirmwareBtn") checkDeviceFirmware()
    if (btn == "checkWifiBtn") checkWifiSignal()
    if (btn == "applyBackgroundMaintenanceBtn") configureBackgroundMaintenance()
    if (btn == "createFastGroupBtn") createOrUpdateFastGroupChildDevice()
    if (btn == "advancedBtn") toggleAdvanced()
    if (btn == "clearAllBtn") clearAllData()
    if (btn?.startsWith("removeRow_")) removeSavedRowIfNoInstalledChild(btn.substring("removeRow_".length()))
}

void handleDiscoveryButtonFallback() {
    // Hubitat can occasionally persist a stray "discoverBtn" setting value across the
    // preferences update cycle even when it was not a real, fresh button click (e.g. every
    // time updated() fires while a discovery run is genuinely still in progress). Auto-starting
    // discovery from here proved unreliable in practice - it could re-trigger mid-flight and
    // reset a run that was already progressing normally. Just clear the stray value; if a click
    // is ever genuinely missed, the user can press Discovery again.
    try { app.removeSetting("discoverBtn") } catch (Throwable t) { log.debug "app.removeSetting(...) failed: ${t.message}" }
}

def mainPage(params = null) {
    if (settings?.traceLogging) log.debug "TRACE mainPage ${traceState()}"
    initialiseState()
    ensureCurrentSchedules()
    // A run stuck as "running" would otherwise keep this page refreshing every 3 seconds forever.
    recoverAbandonedDiscovery("started over 10 minutes ago")
    Boolean advanced = atomicState.showAdvanced == true

    // Auto-refresh only while discovery is running. Leaving refresh on permanently makes
    // Hubitat re-render the page while editing text, ticking boxes, or selecting table text.
    if (isDiscoveryRunning()) {
        return dynamicPage(name: "mainPage", title: "v${APP_VERSION}", install: true, uninstall: true, refreshInterval: 3) {
            renderMainPageContent(advanced)
        }
    }

    return dynamicPage(name: "mainPage", title: "v${APP_VERSION}", install: true, uninstall: true) {
        renderMainPageContent(advanced)
    }
}

void renderMainPageContent(Boolean advanced) {
    section("<b>LIFX discovery</b>") {
        paragraph "Go to <a href='https://cloud.lifx.com/' target='_blank'>https://cloud.lifx.com/</a>, log in using your LIFX credentials, then use the top-right account menu to acquire a Personal Access Token. Paste that token below before running Discovery."
        input "lifxCloudToken", "password",
            title: "LIFX Personal Access Token",
            defaultValue: "",
            required: false,
            submitOnChange: true
        if (atomicState.tokenError) {
            paragraph "<div style='font-weight:bold;color:#cc0000'>${atomicState.tokenError}</div>"
        }
        input "discoverBtn", "button", title: "Discovery", submitOnChange: true
        if ((atomicState.status ?: "idle") == "validating") {
            paragraph "<div style='font-weight:bold;color:#0066cc'>Validating existing devices...</div>"
        } else if (isDiscoveryRunning()) {
            paragraph "<div style='font-weight:bold;color:#cc0000'>Scanning for new devices, please wait - this typically takes 2-3 minutes, and can take longer the first time or after Clear saved discovery data</div>"
            paragraph phaseHtml()
            paragraph discoveryStepHtml()
        } else if ((atomicState.status ?: "idle") == "complete") {
            paragraph "<div style='font-weight:bold;color:#008000'>Discovery Complete</div>"
        }
        input "childNamePrefix", "text",
            title: "<b>Optional child device name prefix</b>",
            description: "Example: Lounge. Leave blank to use the detected label exactly.",
            required: false,
            submitOnChange: false

        Map childOptions = childCreationOptions()
        if (childOptions) {
            paragraph childCreationActionHtml()
            paragraph "<b>Select and optionally rename discovered lights</b><br/>Tick the lights to create or update. To rename a light, enter a local Hubitat name directly below that discovered light entry, then click Apply local names before creating/updating child devices. Blank rename fields are ignored. This does not rename the light in LIFX Cloud."
            childOptions.each { uid, title ->
                String uidText = uid.toString()
                Map row = childCreationRowsByUid()[normalisedUid(uidText)] as Map
                String detected = html((row?.label ?: uidText).toString())
                String currentLocal = html((row?.customLabel ?: row?.localLabel ?: "").toString().trim())

                Boolean defaultSelected = childSelectDefault(uidText)
                // Only persist the default the first time this row's checkbox setting appears -
                // otherwise an explicit untick is undone on every subsequent page render for as
                // long as the row's IP-change condition remains true.
                if (defaultSelected && settings[childSelectSettingName(uidText)] == null) {
                    try { app.updateSetting(childSelectSettingName(uidText), [type: "bool", value: true]) } catch (Throwable t) { log.debug "app.updateSetting(...) failed: ${t.message}" }
                }
                input childSelectSettingName(uidText), "bool",
                    title: title.toString(),
                    defaultValue: defaultSelected,
                    required: false,
                    submitOnChange: true

                input discoveredLightRenameSettingName(uidText), "text",
                    title: "",
                    description: currentLocal ? "Current override: ${currentLocal}. Leave blank to keep it." : "Leave blank to keep detected name: ${detected}",
                    defaultValue: "Optional alternative local name",
                    required: false,
                    submitOnChange: false
            }
            input "renameDiscoveredLightsBtn", "button", title: "Apply local names", submitOnChange: true
            input masterSwitchSelectSettingName(), "bool",
                title: masterSwitchListEntryTitle(),
                defaultValue: true,
                required: false,
                submitOnChange: true
            input "createSelectedChildrenBtn", "button", title: "Create / update selected child devices", submitOnChange: true
            input "createAllChildrenBtn", "button", title: "Create / update all listed child devices", submitOnChange: true
        } else {
            paragraph "No creation-ready devices yet. Run Discovery first."
        }

        paragraph "Resets this app's saved device-preparation table and discovery diagnostics back to empty. Installed Hubitat child devices are not affected and do not need to be recreated."
        input "clearAllBtn", "button", title: "Clear saved discovery data", submitOnChange: true
        input "advancedBtn", "button", title: advanced ? "Hide advanced" : "Advanced", submitOnChange: true
    }

    if (atomicState.childCreateResult) {
        section("<b>Child device creation</b>") {
            paragraph atomicState.childCreateResult
        }
        // Shown once, on the render that immediately follows the action that set it - a later,
        // independent page open no longer shows it, so a stale result isn't mistaken for current state.
        atomicState.childCreateResult = ""
    }

    if (atomicState.discoveredRenameResult) {
        section("<b>Discovered light rename</b>") {
            paragraph atomicState.discoveredRenameResult
        }
        atomicState.discoveredRenameResult = ""
    }

    section("<b>Device preparation table</b>") {
        paragraph curatedTableHtml()
    }

    if (advanced) {
        section("<b>Advanced status</b>") {
            paragraph statusHtml()
        }
        section("<b>Network discovery</b>") {
            paragraph "LAN discovery derives the hub's own /24 subnet automatically (e.g. a hub at 192.168.1.5 sweeps 192.168.1.1-254). Hubitat doesn't expose the hub's actual subnet mask, so this can't be auto-detected precisely - leave this blank unless your LIFX devices are genuinely outside the hub's own /24 (e.g. a larger /23 or /22 network, or a different VLAN)."
            input "subnetPrefixOverride", "text",
                title: "Optional subnet prefix override",
                description: "Example: 192.168.1. (with the trailing dot). Leave blank for automatic detection.",
                required: false,
                submitOnChange: true
            String rawSubnetOverride = subnetPrefixOverride?.toString()?.trim()
            if (rawSubnetOverride && !normalisedSubnetPrefix(rawSubnetOverride)) {
                paragraph "<div style='font-weight:bold;color:#cc0000'>'${html(rawSubnetOverride)}' is not a valid subnet prefix - expected three numbers 0-255 separated by dots, e.g. 192.168.1. Falling back to automatic detection until this is corrected.</div>"
            }
        }
        section("<b>Optional child status polling</b>") {
            paragraph "Polls installed LIFX child devices over LAN for on/off state only. This is intentionally lightweight and does not run firmware discovery or full device refresh."
            input "lifxStatusPollingEnabled", "bool",
                title: "Enable timed on/off status polling",
                defaultValue: false,
                required: false,
                submitOnChange: true
            input "lifxStatusPollIntervalMinutes", "enum",
                title: "Status polling interval",
                options: ["1":"1 minute", "2":"2 minutes", "5":"5 minutes", "10":"10 minutes", "15":"15 minutes", "30":"30 minutes"],
                defaultValue: "2",
                required: false,
                submitOnChange: true
            input "applyStatusPollingBtn", "button", title: "Apply polling settings", submitOnChange: true
            input "pollStatusNowBtn", "button", title: "Poll status now", submitOnChange: true
            if (atomicState.statusPollingResult) { paragraph atomicState.statusPollingResult; atomicState.statusPollingResult = "" }
        }
        section("<b>Status from the LIFX Cloud</b>") {
            paragraph "Once a minute, reads every light's on/off, brightness and colour from the LIFX Cloud with the token above, and updates a light here only when it differs, so changes made in the LIFX app, by Google or by a LIFX schedule show in Hubitat. One request a minute for all lights."
            input "lifxCloudStatusEnabled", "bool",
                title: "Follow light changes from the LIFX Cloud",
                defaultValue: true,
                required: false,
                submitOnChange: true
            input "applyCloudStatusBtn", "button", title: "Apply", submitOnChange: true
            input "pollCloudStatusNowBtn", "button", title: "Check now", submitOnChange: true
            if (cloudStatusNote) paragraph cloudStatusNote
        }
        section("<b>Firmware check</b>") {
            paragraph "Queries the LIFX LAN firmware version for every saved device with a known IP address, including devices not yet installed as child devices. Manual/on-demand only - not part of automatic Discovery."
            input "checkFirmwareBtn", "button", title: "Check firmware", submitOnChange: true
            if (atomicState.firmwareCheckResult) { paragraph atomicState.firmwareCheckResult; atomicState.firmwareCheckResult = "" }
        }
        section("<b>WiFi signal check</b>") {
            paragraph "Queries the LIFX LAN WiFi signal strength for every saved device with a known IP address, including devices not yet installed as child devices. Manual/on-demand only - not part of automatic Discovery."
            input "checkWifiBtn", "button", title: "Check WiFi signal", submitOnChange: true
            if (atomicState.wifiCheckResult) { paragraph atomicState.wifiCheckResult; atomicState.wifiCheckResult = "" }
        }
        section("<b>Background maintenance</b>") {
            paragraph "Keeps your light list up to date with one automatic Discovery each day at 03:40. You can still press Discovery whenever you add a light or change your network. Firmware and WiFi checks also run once a day. On by default."
            input "backgroundMaintenanceOn", "bool",
                title: "Enable background maintenance",
                defaultValue: true,
                required: false,
                submitOnChange: true
            input "applyBackgroundMaintenanceBtn", "button", title: "Apply background maintenance settings", submitOnChange: true
            if (atomicState.backgroundMaintenanceResult) { paragraph atomicState.backgroundMaintenanceResult; atomicState.backgroundMaintenanceResult = "" }
        }
        section("<b>Troubleshooting</b>") {
            paragraph "Trace logging writes a debug line each time the app runs (every scheduled step, light command, LAN response and page view), with the discovery state at that moment. Leave it off unless you are chasing a problem. It turns itself off an hour after you press Done."
            input "traceLogging", "bool",
                title: "Enable trace logging (deep troubleshooting)",
                defaultValue: false,
                required: false
        }
        section("<b>Breathe / Pulse colour effects</b>") {
            paragraph "Trigger breathe(baseColour, targetColour, speedSeconds, baseBrightness, targetBrightness) or pulse(same) as a Custom Action on any colour-capable bulb or the Master Switch - each rule types its own values (Rule Machine has no dropdown support for custom command parameters). Only the first two are required. Valid colour names: Soft White, White, Daylight, Warm White, Red, Orange, Yellow, Green, Blue, Purple, Pink (case-insensitive). Speed is a plain number of seconds (e.g. 6), leave blank for the default (3.5s breathe, 0.8s pulse). Brightness is 0-100%, leave blank for full brightness. Both run until stopped by a later command (setColor/on/off). Wide hue swings (e.g. green to red) can look choppy rather than smooth - narrower hue gaps or saturation-based pairs (e.g. White to Blue) fade more gently."
        }
        section("<b>Remove rows without an installed device</b>") {
            paragraph "Rows below have no installed Hubitat child device yet - either it was never created, or it was already removed from Hubitat's Devices page (for example, a device deleted from LIFX Cloud). A freshly-discovered device that simply hasn't had a child created yet will also appear here; that is expected, not a sign of a problem. Rows with an installed child device are not listed here; remove the child device from Hubitat's Devices page first if one of those needs clearing."
            List<Map> removable = removableSavedRows()
            if (!removable) {
                paragraph "No removable rows right now."
            } else {
                removable.each { row ->
                    String uid = normalisedUid(row.id ?: row.uid)
                    if (!uid) return
                    input removeRowButtonName(uid), "button",
                        title: "Remove ${html(childLabelForRow(row))} (${uid})",
                        submitOnChange: true
                }
            }
            if (atomicState.rowRemovalResult) { paragraph atomicState.rowRemovalResult; atomicState.rowRemovalResult = "" }
        }
        section("<b>LIFX Cloud source table</b>") {
            paragraph cloudTableHtml()
        }
        section("<b>LAN responses</b>") {
            paragraph lanTableHtml()
        }
    }
}

void initialiseState() {
    if (atomicState.records == null) atomicState.records = [:]
    if (atomicState.byIp == null) atomicState.byIp = [:]
    if (atomicState.cloudLights == null) atomicState.cloudLights = [:]
    if (atomicState.expectedIds == null) atomicState.expectedIds = [:]
    // 1.6.12: the packet sequence counter and the reconciliation token no longer live in state
    // (each forced a state write on every light command); drop the keys older versions left.
    if (state.sequence != null) state.remove("sequence")
    if (state.reconcileToken != null) state.remove("reconcileToken")
    if (atomicState.status == null) atomicState.status = "idle"
    if (atomicState.phase == null) atomicState.phase = "Idle"
    if (atomicState.stats == null) atomicState.stats = emptyStats()
    if (atomicState.cloudStatus == null) atomicState.cloudStatus = "not tested"
    if (atomicState.curatedReady == null) atomicState.curatedReady = true
    if (atomicState.curatedRows == null) saveCuratedRows([:])
    if (atomicState.discoveryMode == null) atomicState.discoveryMode = "cloud-led"
    if (atomicState.showAdvanced == null) atomicState.showAdvanced = false
    if (atomicState.childCreateResult == null) atomicState.childCreateResult = ""
    if (atomicState.discoveredRenameResult == null) atomicState.discoveredRenameResult = ""
    if (atomicState.statusPollingResult == null) atomicState.statusPollingResult = ""
    if (atomicState.firmwareCheckResult == null) atomicState.firmwareCheckResult = ""
    if (atomicState.rowRemovalResult == null) atomicState.rowRemovalResult = ""
    if (lifxCloudToken == null) app.updateSetting("lifxCloudToken", [type: "password", value: ""])
    if (fastGroupName == null) app.updateSetting("fastGroupName", [type: "text", value: "LIFX MASTER SWITCH"])
    // Default only when unset - this runs on every mainPage() render, so writing the default
    // unconditionally here would silently re-tick an explicit false back to true on the next page load.
    try {
        String settingName = masterSwitchSelectSettingName()
        if (settings[settingName] == null) app.updateSetting(settingName, [type: "bool", value: true])
    } catch (Throwable t) { log.debug "app.updateSetting(...) failed: ${t.message}" }
}

Map emptyStats() {
    [cloudLights:0, expected:0, matched:0, missing:0, broadcastPulses:0, secondBroadcastPulses:0, sweepSent:0, sweepTotal:0, sweepSkipped:0, retryPass:0, rawResponses:0, service:0, version:0, errors:0, lanOnly:0]
}

// ---------------- Cloud-first locator flow ----------------

Boolean isDiscoveryRunning() {
    return ((atomicState.status ?: "idle") in ["validating", "cloud", "starting-lan", "broadcast", "sweep"])
}

// A run that has looked "in progress" for far longer than the documented worst case (2 minutes)
// is treated as abandoned rather than blocking every future Discovery click forever. This is a
// deliberately generous ceiling - it only exists as a recovery path if something upstream leaves
// status stuck without ever reaching "complete" or an error state.
Boolean isDiscoveryRunStale() {
    Long startedAt = (atomicState.discoveryRunStartedAt ?: 0L) as Long
    if (!startedAt) return true
    return (now() - startedAt) > STALE_RUN_THRESHOLD_MS
}

// Cancels only discovery's own scheduled callbacks, leaving unrelated jobs (status polling,
// firmware-check resend) untouched - a bare unschedule() previously wiped out every scheduled
// job app-wide whenever discovery started or stopped.
void cancelDiscoveryJobs() {
    DISCOVERY_SCHEDULED_JOBS.each { jobName ->
        try { unschedule(jobName) } catch (Throwable t) { log.debug "unschedule(${jobName}) failed: ${t.message}" }
    }
}

void toggleAdvanced() {
    atomicState.showAdvanced = !(atomicState.showAdvanced == true)
}

void startCombinedDiscovery() {
    // Hubitat can route a single Discovery click through both appButtonHandler() and the
    // updated()-triggered handleDiscoveryButtonFallback() (see that method's comment). Without
    // this guard, the second invocation would reset validationStartedAt and the in-flight probe
    // state from the first invocation mid-flight, making every row look unconfirmed and falling
    // through to a full rediscovery even though nothing actually failed to respond.
    if (settings?.traceLogging) log.debug "TRACE startCombinedDiscovery ${traceState()}"
    recoverAbandonedDiscovery("started over 10 minutes ago")
    if (isDiscoveryRunning()) {
        log.info "Discovery already running - ignoring duplicate start request"
        return
    }
    cancelDiscoveryJobs()
    String token = configuredLifxCloudToken()
    if (!token) {
        atomicState.status = "idle"
        atomicState.phase = "Discovery not started"
        atomicState.tokenError = "LIFX Personal Access Token is required before Discovery can run. Go to https://cloud.lifx.com/, log in with your LIFX credentials, then use the top-right account menu to acquire a Personal Access Token."
        atomicState.lastDiscoveryStatus = atomicState.tokenError
        log.warn atomicState.tokenError
        return
    }
    atomicState.tokenError = null
    atomicState.runLanAfterCloud = true
    // Self-rescheduling callbacks (broadcastPulse, processSweepBatch) capture this at entry and
    // re-check it before rescheduling themselves, so a callback from a superseded run stops
    // instead of continuing to run in parallel with - and corrupting the state of - a fresh run.
    atomicState.discoveryRunId = ((atomicState.discoveryRunId ?: 0) as Integer) + 1
    atomicState.discoveryRunStartedAt = now()
    atomicState.records = [:]
    atomicState.byIp = [:]
    atomicState.stats = emptyStats()
    atomicState.status = "validating"
    atomicState.discoveryMode = "cloud-led"
    atomicState.phase = "Validating existing device IP addresses before rediscovery"
    atomicState.cloudStatus = "not tested"
    atomicState.curatedReady = false
    state.sweepQueue = []
    // Deferred (not called directly) so the page render triggered by this very button click shows
    // the genuine starting point - validating, step 1, 0% - before any real work begins, instead of
    // racing ahead synchronously (see DISCOVERY_START_RENDER_DELAY_MS).
    runInMillis(DISCOVERY_START_RENDER_DELAY_MS, "startValidationProbe")
}

// Before wiping any saved IP/UID data, send a unicast probe to each row's currently-known IP.
// Rows that answer within the validation window are left untouched; only rows that fail to
// respond are cleared and handed to the full broadcast/sweep rediscovery cycle. The probe is
// sent twice (immediate + a follow-up resend) and given a multi-second window, mirroring the
// resilience of the existing broadcast phase rather than relying on a single quick packet.
// Called via runInMillis() from startCombinedDiscovery(), not directly.
@SuppressWarnings("unused")
void startValidationProbe() {
    if (settings?.traceLogging) log.debug "TRACE startValidationProbe ${traceState()}"
    Map curated = atomicState.curatedRows ?: [:]
    List<String> knownIps = curated.values()
        .collect { (it as Map)?.ip?.toString()?.trim() }
        .findAll { it }
        .unique()

    if (!knownIps) {
        beginFullLanRediscoveryCycle()
        return
    }

    atomicState.validationStartedAt = now()
    atomicState.phase = "Validating ${knownIps.size()} known device IP address(es) before rediscovery"
    state.validationIps = knownIps
    knownIps.each { ip -> sendLifx(ip, LIFX_MSG.GET_SERVICE); pauseExecution(VALIDATION_PROBE_PACE_MS) } // unicast probe
    runInMillis(VALIDATION_RESEND_DELAY_MS, "resendValidationProbe")
}

@SuppressWarnings("unused")
void resendValidationProbe() {
    if (settings?.traceLogging) log.debug "TRACE resendValidationProbe ${traceState()}"
    if ((atomicState.status ?: "") != "validating") return
    Integer myRunId = (atomicState.discoveryRunId ?: 0) as Integer
    List<String> ips = (state.validationIps ?: []) as List<String>
    if (allValidationIpsConfirmed(ips)) {
        clearUnconfirmedLanDiscoveryFields()
        beginFullLanRediscoveryCycle()
        return
    }
    ips.each { ip -> sendLifx(ip, LIFX_MSG.GET_SERVICE); pauseExecution(VALIDATION_PROBE_PACE_MS) } // unicast probe, resent in case the first packet was dropped
    if (((atomicState.discoveryRunId ?: 0) as Integer) != myRunId) return
    runInMillis(VALIDATION_FINISH_DELAY_MS, "finishValidationProbe")
}

@SuppressWarnings("unused")
void finishValidationProbe() {
    if (settings?.traceLogging) log.debug "TRACE finishValidationProbe ${traceState()}"
    if ((atomicState.status ?: "") != "validating") return
    clearUnconfirmedLanDiscoveryFields()
    beginFullLanRediscoveryCycle()
}

Boolean allValidationIpsConfirmed(List<String> ips) {
    if (!ips) return true
    Map curated = atomicState.curatedRows ?: [:]
    Long validationStartedAt = (atomicState.validationStartedAt ?: 0L) as Long
    List<String> confirmedIps = curated.values()
        .collect { it as Map }
        .findAll { row -> row.ip && row.lanLastSeen && (row.lanLastSeen as Long) >= validationStartedAt }
        .collect { (it as Map).ip.toString() }
    return ips.every { confirmedIps.contains(it) }
}

void beginFullLanRediscoveryCycle() {
    if (settings?.traceLogging) log.debug "TRACE beginFullLanRediscoveryCycle ${traceState()}"
    atomicState.status = "cloud"
    atomicState.phase = "Network Discovery in progress - this typically takes 2-3 minutes, and can take longer the first time or after Clear saved discovery data, please wait for it to complete"
    atomicState.cloudStatus = "retrieving"
    fetchCloudLights(false)
}

void clearLanFieldsForRow(Map row) {
    row.previousIp = row.ip ?: row.previousIp
    row.ip = ""
    row.port = row.port ?: LIFX_PORT
    // A failed reachability probe clears reachability, not durable identity. Once a row has an
    // installed child, lanUid (and lanUidAlt) are the only things that let a later response - in
    // whichever MAC flavour it happens to report - re-find this exact row and DNI (see
    // findCuratedMatchForLanUid()). Blanking lanUid here would force childDniForRow() to fall back
    // toward the Cloud UID for matching purposes and could re-orphan an already-installed device.
    if (!getChildDevice(childDniForRow(row))) {
        row.lanUid = ""
        row.lanMac = ""
        row.mac = ""
        row.sourceMac = ""
    }
    row.controlUid = ""
    row.protocolTargetUid = ""
    row.target = ""
    row.lanLastSeen = null
    row.status = "Awaiting LAN rediscovery"
}

// Only clears rows whose IP did not answer the validation probe sent from startValidationProbe().
// A row counts as confirmed when its lanLastSeen timestamp was refreshed at or after the probe
// was sent, since parseLifx() updates matching curated rows in place as responses arrive.
void clearUnconfirmedLanDiscoveryFields() {
    Map curated = atomicState.curatedRows ?: [:]
    if (!curated) return
    Long validationStartedAt = (atomicState.validationStartedAt ?: 0L) as Long
    curated.each { k, v ->
        Map row = (v ?: [:]) as Map
        Long lanLastSeen = row.lanLastSeen as Long
        Boolean confirmedDuringValidation = row.ip && lanLastSeen && lanLastSeen >= validationStartedAt
        if (!confirmedDuringValidation) clearLanFieldsForRow(row)
        curated[k] = row
    }
    saveCuratedRows(curated)
}

void startLanDiscovery() {
    if (settings?.traceLogging) log.debug "TRACE startLanDiscovery ${traceState()}"
    cancelDiscoveryJobs()
    atomicState.records = [:]
    atomicState.byIp = [:]
    atomicState.stats = emptyStats()
    atomicState.status = "starting-lan"
    atomicState.phase = "Preparing LAN discovery from saved device table"
    atomicState.curatedReady = true
    atomicState.started = now()
    atomicState.lastResponse = 0L
    state.sweepQueue = []

    Map curated = atomicState.curatedRows ?: [:]

    if (!curated) {
        atomicState.discoveryMode = "lan-only"
        atomicState.expectedIds = [:]
        Map stats = atomicState.stats ?: emptyStats()
        stats.cloudLights = 0
        stats.expected = 0
        stats.matched = 0
        stats.missing = 0
        atomicState.stats = stats
        atomicState.phase = "No saved cloud device table - LAN discovery will build LAN-only curated rows"
        startInitialBroadcast()
        return
    }

    atomicState.discoveryMode = "cloud-led"
    atomicState.expectedIds = curated.collectEntries { k, v -> [(k.toString()): true] }
    Map stats = atomicState.stats ?: emptyStats()
    stats.cloudLights = curated.size()
    stats.expected = expectedCloudLanDiscoveryCount() ?: curated.size()
    stats.matched = discoveredCloudLanCount()
    stats.missing = Math.max(0, ((stats.expected ?: 0) as Integer) - discoveredCloudLanCount())
    atomicState.stats = stats

    // Always run at least the initial broadcast pass, even when every cloud-known device already
    // has a cached IP - broadcast is the only phase that can discover a device with no cloud
    // presence at all (sweep only probes already-known/expected addresses), so skipping straight to
    // "complete" here silently denied LAN-only devices any chance to be found on a routine re-run.
    startInitialBroadcast()
}


void mergeCloudIntoCurated(Map cloud) {
    Map curated = atomicState.curatedRows ?: [:]
    Set<String> touchedKeys = [] as Set
    cloud.each { id, light ->
        Map c = light as Map
        String uid = normaliseCloudId(id)
        if (!uid) return
        // If this cloud device was previously tracked as a LAN-only row (no cloud presence at the
        // time it was first seen), reconcile into that existing row instead of creating a second,
        // orphaned one under the cloud ID key - otherwise a device that leaves and later rejoins
        // Cloud ends up with two curatedRows entries, risking a genuine duplicate child device if
        // the new (still-childless) entry gets created before a LAN response ever reconciles them.
        String key = curated.containsKey(uid) ? uid : (reconcilableLanOnlyKey(uid, curated) ?: uid)
        Map row = (curated[key] ?: [:]) as Map
        row.id = uid
        row.uid = uid
        // Explicit provenance - cloudUidForRow() returns row.id/row.uid regardless of whether they
        // came from a real Cloud fetch or were repurposed from a LAN MAC by mergeLanOnlyIntoCurated(),
        // so callers that need to know "is this genuinely cloud-backed" (expectedCloudLanDiscoveryCount(),
        // discoveredCloudLanCount()) check this field instead.
        row.origin = "cloud"
        row.label = c.label ?: row.label
        row.groupName = c.groupName ?: row.groupName
        row.locationName = c.locationName ?: row.locationName
        row.connected = c.connected
        row.productName = c.productName ?: row.productName
        row.productIdentifier = c.productIdentifier ?: row.productIdentifier
        row.hasColor = c.hasColor
        row.hasVariableColorTemp = c.hasVariableColorTemp
        row.hasIr = c.hasIr
        row.hasChain = c.hasChain
        row.hasMatrix = c.hasMatrix
        row.hasMultizone = c.hasMultizone
        row.minKelvin = c.minKelvin
        row.maxKelvin = c.maxKelvin
        row.lastSeenCloud = c.lastSeenCloud
        row.secondsSinceSeen = c.secondsSinceSeen
        row.capability = cloudCapability(row)
        row.driverMode = cloudDriverMode(row)
        row.cloudUpdated = now()
        // Reappearing after a prior "missing" call clears the flag - a device can legitimately
        // rejoin LIFX Cloud (re-added to the account, connectivity restored on LIFX's side, etc.).
        row.cloudMissing = false
        row.status = row.ip ? (row.status ?: "Cloud refreshed - LAN IP retained") : "Cloud refreshed - LAN IP missing"
        curated[key] = row
        touchedKeys << key
    }
    // A device removed from (or no longer visible to) LIFX Cloud never gets touched by the loop
    // above - only every call site of this function represents a confirmed successful full Cloud
    // fetch (the single caller only reaches here after a genuine 2xx response), so "not touched
    // this call" reliably means "no longer in Cloud", not "the fetch was partial/failed". Only
    // rows already marked genuinely cloud-backed are considered - never touch row.origin itself,
    // and never delete the row, so an installed child device survives this exactly like every
    // other reconciliation path in this file already preserves it.
    curated.each { key, value ->
        Map row = value as Map
        if (row.origin == "cloud" && !touchedKeys.contains(key)) {
            row.cloudMissing = true
            row.status = row.ip ? "No longer in LIFX Cloud - LAN IP retained" : "No longer in LIFX Cloud - LAN IP missing"
        }
    }
    saveCuratedRows(curated)
}

// Finds a LAN-only row whose key is this cloud ID's exact or adjacent (cloud+1/cloud-1) match, so
// mergeCloudIntoCurated() can reconcile into it instead of creating a duplicate. Same "don't guess
// if ambiguous" principle as findCuratedMatchForLanUid()'s own adjacent-UID step - returns null
// rather than picking arbitrarily if more than one LAN-only row could plausibly be this device.
String reconcilableLanOnlyKey(String cloudId, Map curated) {
    String cid = normalisedUid(cloudId)
    if (!cid || !curated) return null
    List<String> candidates = []
    curated.each { k, v ->
        Map row = v as Map
        if ((row?.origin ?: "") != "lan-only") return
        String type = uidMatchType(cid, k?.toString())
        if (type) candidates << k.toString()
    }
    return candidates.size() == 1 ? candidates[0] : null
}

String configuredLifxCloudToken() {
    String token = lifxCloudToken?.toString()?.trim()
    return token
}

void fetchCloudLights(Boolean cloudOnly) {
    String token = configuredLifxCloudToken()
    if (!token) {
        atomicState.lastDiscoveryStatus = "LIFX Cloud token is required for cloud discovery. Enter a Personal Access Token and run Discovery again."
        log.warn "LIFX Cloud token is not configured"
        return
    }

    try {
        httpGet([
            uri: "https://api.lifx.com",
            path: "/v1/lights/all",
            headers: [
                "Authorization": "Bearer ${token}",
                "Accept": "application/json"
            ],
            contentType: "application/json",
            timeout: 20
        ]) { resp ->
            Integer code = resp?.status as Integer
            if (code < 200 || code >= 300) {
                // A rate-limited, auth-failed or transient cloud response used to just stop here,
                // even when LAN-only discovery using saved metadata could still proceed - mirror
                // the catch block below's fallback behaviour instead of stranding it.
                String reason = (code == 401 || code == 403) ? "authentication failed - check your LIFX Cloud token" :
                    code == 429 ? "rate limited by LIFX Cloud" :
                    code >= 500 ? "LIFX Cloud server error" : "unexpected response"
                atomicState.cloudStatus = "HTTP ${code} - ${reason}"
                if (atomicState.runLanAfterCloud == true) {
                    atomicState.runLanAfterCloud = false
                    atomicState.phase = "Cloud API ${reason} (HTTP ${code}) - falling back to LAN-only discovery"
                    startLanDiscovery()
                } else {
                    atomicState.status = "cloud-error"
                    atomicState.phase = "Cloud API ${reason} (HTTP ${code})"
                    atomicState.curatedReady = true
                }
                return
            }

            List lights = []
            if (resp?.data instanceof List) lights = resp.data as List
            else if (resp?.data) lights = [resp.data]

            Map cloud = [:]
            lights.each { item ->
                Map light = flattenCloudLight(item as Map)
                String id = normaliseCloudId(light.id)
                if (id) {
                    light.id = id
                    cloud[id] = light
                }
            }

            atomicState.cloudLights = cloud
            mergeCloudIntoCurated(cloud)
            atomicState.expectedIds = (atomicState.curatedRows ?: [:]).collectEntries { k, v -> [(k.toString()): true] }

            Map stats = atomicState.stats ?: emptyStats()
            stats.cloudLights = cloud.size()
            stats.expected = expectedCloudLanDiscoveryCount() ?: (atomicState.curatedRows ?: [:]).size()
            stats.matched = discoveredCloudLanCount()
            stats.missing = Math.max(0, stats.expected - stats.matched)
            atomicState.stats = stats

            atomicState.cloudStatus = "OK - ${cloud.size()} cloud light(s) returned"
            if (atomicState.runLanAfterCloud == true) {
                atomicState.runLanAfterCloud = false
                startLanDiscovery()
            } else {
                atomicState.status = "complete"
                atomicState.phase = cloud.isEmpty() ? "No cloud lights returned" : "Cloud discovery complete - saved device table updated"
                atomicState.curatedReady = true
            }
        }
    } catch (Throwable t) {
        atomicState.cloudStatus = "ERROR - ${safeMessage(t.message)}"
        if (atomicState.runLanAfterCloud == true) {
            atomicState.runLanAfterCloud = false
            startLanDiscovery()
        } else {
            atomicState.status = "cloud-error"
            atomicState.phase = "Cloud API error"
            atomicState.curatedReady = true
        }
    }
}

// Broadcast reaches every device on the subnet for a handful of packets, versus the sweep's
// one-packet-per-candidate-address cost, so it's worth giving it a much longer, more patient
// run before falling back to the expensive full sweep - see broadcastPulse() for pacing.
void startInitialBroadcast() {
    if (settings?.traceLogging) log.debug "TRACE startInitialBroadcast ${traceState()}"
    startBroadcastPhase("initial", "Initial broadcast discovery (up to 45 seconds)", BROADCAST_DURATION_MS)
}

void startSecondBroadcast() {
    if (settings?.traceLogging) log.debug "TRACE startSecondBroadcast ${traceState()}"
    if (allExpectedFound()) {
        finishLocator("Discovery completed - all expected cloud devices have LAN IPs")
        return
    }
    startBroadcastPhase("second", "Second broadcast discovery pass after sweep (up to 45 seconds)", BROADCAST_DURATION_MS)
}

void startBroadcastPhase(String stage, String phaseText, Long durationMs) {
    if (settings?.traceLogging) log.debug "TRACE startBroadcastPhase stage=${stage} ${traceState()}"
    atomicState.status = "broadcast"
    atomicState.broadcastStage = stage
    atomicState.phase = phaseText
    atomicState.broadcastUntil = now() + durationMs
    runInMillis(BROADCAST_PULSE_START_DELAY_MS, "broadcastPulse")
}

@SuppressWarnings("unused")
void broadcastPulse() {
    if (settings?.traceLogging) log.debug "TRACE broadcastPulse ${traceState()}"
    if ((atomicState.status ?: "") != "broadcast") return
    Integer myRunId = (atomicState.discoveryRunId ?: 0) as Integer

    String stage = atomicState.broadcastStage ?: "initial"
    Integer pulsesSoFar = ((atomicState.stats ?: emptyStats()).broadcastPulses ?: 0) as Integer

    // See MIN_INITIAL_BROADCAST_PULSES: the initial stage keeps sending for a minimum window even
    // once cloud-known devices are all satisfied, so a LAN-only device gets a real chance to answer.
    // Later stages (chasing cloud-known stragglers only) still exit the instant they're satisfied.
    Boolean readyToFinish = allExpectedFound() && (stage != "initial" || pulsesSoFar >= MIN_INITIAL_BROADCAST_PULSES)
    if (readyToFinish) {
        finishLocator("Discovery completed - all expected cloud devices have LAN IPs")
        return
    }

    if (now() >= ((atomicState.broadcastUntil ?: 0L) as Long)) {
        if (stage == "initial") {
            startSweepPhase("fast", 1, SWEEP_PAUSE_FAST_MS, "secondBroadcast")
        } else {
            startRetrySweep(1)
        }
        return
    }

    broadcastTargets().each { ip ->
        sendLifx(ip.toString(), LIFX_MSG.GET_SERVICE)
        sendLifx(ip.toString(), LIFX_MSG.GET_VERSION)
    }

    Map stats = atomicState.stats ?: emptyStats()
    if (stage == "second") {
        stats.secondBroadcastPulses = ((stats.secondBroadcastPulses ?: 0) as Integer) + 1
    } else {
        stats.broadcastPulses = ((stats.broadcastPulses ?: 0) as Integer) + 1
    }
    atomicState.stats = stats
    if (((atomicState.discoveryRunId ?: 0) as Integer) != myRunId) return
    // Broadcast pulses go through the same rate-limited hub command queue as the sweep, so this
    // is paced conservatively too (4 packets/pulse) rather than the original 500ms/8-packets-
    // per-second rate that contributed to the "pending hub commands" backlog.
    runInMillis(BROADCAST_PULSE_INTERVAL_MS, "broadcastPulse")
}

void startRetrySweep(Integer pass) {
    if (settings?.traceLogging) log.debug "TRACE startRetrySweep pass=${pass} ${traceState()}"
    if (allExpectedFound()) {
        finishLocator("Discovery completed - all expected cloud devices have LAN IPs")
        return
    }
    startSweepPhase("retry", pass, SWEEP_PAUSE_FAST_MS, pass < 2 ? "retryNext" : "slowSweep")
}

void startSlowSweep() {
    if (settings?.traceLogging) log.debug "TRACE startSlowSweep ${traceState()}"
    if (allExpectedFound()) {
        finishLocator("Discovery completed - all expected cloud devices have LAN IPs")
        return
    }
    startSweepPhase("slow", 1, SWEEP_PAUSE_SLOW_MS, "finish")
}

void startSweepPhase(String kind, Integer pass, Integer pauseMs, String after) {
    if (settings?.traceLogging) log.debug "TRACE startSweepPhase kind=${kind} pass=${pass} ${traceState()}"
    if (allExpectedFound()) {
        finishLocator("Discovery completed - all expected cloud devices have LAN IPs")
        return
    }

    atomicState.status = "sweep"
    atomicState.sweepKind = kind
    atomicState.sweepPass = pass
    atomicState.sweepPauseMs = pauseMs
    atomicState.afterSweep = after

    if (kind == "fast") {
        atomicState.phase = "Fast /24 locator sweep - ${pauseMs} ms per host"
    } else if (kind == "retry") {
        atomicState.phase = "Retry sweep ${pass} of 2 - ${pauseMs} ms per host, skipping already matched cloud devices"
    } else {
        atomicState.phase = "Slow fallback sweep - ${pauseMs} ms per host, skipping already matched cloud devices"
    }

    String subnet = hubSubnet()
    if (!subnet) {
        atomicState.status = "error"
        atomicState.phase = "Unable to determine hub subnet"
        atomicState.curatedReady = true
        return
    }

    Map byIp = atomicState.byIp ?: [:]
    List queue = []
    Integer skipped = 0
    for (int host = 1; host <= 254; host++) {
        String ip = "${subnet}${host}"
        Boolean skip = false
        if (kind == "fast") {
            // Initial fast sweep skips IPs that already responded during first broadcast.
            skip = byIp[ip] != null
        } else {
            // Retry sweeps only skip IPs already matched to cloud. LAN-only IPs may be retried.
            skip = isIpAlreadyMatchedToCloud(ip)
        }
        if (skip) skipped++ else queue << ip
    }

    state.sweepQueue = queue
    Map stats = atomicState.stats ?: emptyStats()
    stats.sweepTotal = queue.size()
    stats.sweepSent = 0
    stats.sweepSkipped = skipped
    stats.retryPass = kind == "retry" ? pass : (kind == "slow" ? 3 : 0)
    atomicState.stats = stats

    runInMillis(SWEEP_BATCH_START_DELAY_MS, "processSweepBatch")
}

@SuppressWarnings("unused")
void processSweepBatch() {
    if (settings?.traceLogging) log.debug "TRACE processSweepBatch ${traceState()}"
    if ((atomicState.status ?: "") != "sweep") return
    Integer myRunId = (atomicState.discoveryRunId ?: 0) as Integer

    if (allExpectedFound()) {
        finishLocator("Discovery completed - all expected cloud devices have LAN IPs")
        return
    }

    List queue = state.sweepQueue ?: []
    if (!queue) {
        String after = atomicState.afterSweep ?: "finish"
        if (after == "secondBroadcast") {
            startSecondBroadcast()
        } else if (after == "retryNext") {
            startRetrySweep(((atomicState.sweepPass ?: 1) as Integer) + 1)
        } else if (after == "slowSweep") {
            startSlowSweep()
        } else {
            Map curatedSnapshot = atomicState.curatedRows ?: [:]
            List<String> snapshotDump = curatedSnapshot.values()
                .collect { it as Map }
                .collect { r -> "${r.id ?: r.uid}:${r.label ?: '?'}:connected=${r.connected}:ip=${(r.ip ?: '').toString() ?: 'NONE'}".toString() }
            log.debug "finishLocator triggered from processSweepBatch() queue-exhausted path. expected=${expectedCloudLanDiscoveryCount()}, found=${discoveredCloudLanCount()}. Full snapshot: ${snapshotDump}"
            finishLocator("Resilient IP location cycle complete")
        }
        return
    }

    Integer pauseMs = ((atomicState.sweepPauseMs ?: 50) as Integer)
    // Batch size and inter-batch delay were previously 10 / 20ms - aggressive enough that
    // Hubitat's own "pending hub commands" backpressure warning reached 80+ queued sends during
    // a sweep (escalating to platform-level "consider disabling app/device" errors), meaning
    // outbound LAN packets were being queued far faster than the hub could actually dispatch
    // them (seen directly in hub logs). Sending fewer packets per batch and giving more time
    // between batches lets the hub's outbound queue drain in between.
    Integer batchSize = Math.min(SWEEP_BATCH_SIZE, queue.size())
    for (int i = 0; i < batchSize; i++) {
        if (allExpectedFound()) break
        String ip = queue.remove(0).toString()
        sendLifx(ip, LIFX_MSG.GET_VERSION) // exposes MAC + product/version
        Map stats = atomicState.stats ?: emptyStats()
        stats.sweepSent = ((stats.sweepSent ?: 0) as Integer) + 1
        atomicState.stats = stats
        // Blocks this scheduled job (processSweepBatch, self-rescheduled via runInMillis) for up
        // to batchSize x pauseMs ms per batch cycle across the whole subnet sweep.
        pauseExecution(pauseMs)
    }
    state.sweepQueue = queue
    if (((atomicState.discoveryRunId ?: 0) as Integer) != myRunId) return
    runInMillis(SWEEP_BATCH_INTERVAL_MS, "processSweepBatch")
}

Boolean isIpAlreadyMatchedToCloud(String ip) {
    if (!ip) return false
    Map byIp = atomicState.byIp ?: [:]
    String lanUid = byIp[ip]?.toString()
    if (!lanUid) return false
    return findCuratedMatchForLanUid(lanUid, atomicState.curatedRows ?: [:]) != null
}

void finishLocator(String reason) {
    if (settings?.traceLogging) log.debug "TRACE finishLocator reason=${reason} ${traceState()}"
    cancelDiscoveryJobs()
    state.sweepQueue = []
    updateMatchStats()
    atomicState.status = "complete"
    atomicState.phase = "Discovery completed"
    atomicState.curatedReady = true
    refreshMasterSwitchMembership()
    configureStatusPolling(false)
}

void stopLocator() {
    if (settings?.traceLogging) log.debug "TRACE stopLocator ${traceState()}"
    cancelDiscoveryJobs()
    if ((atomicState.status ?: "idle") in ["validating", "cloud", "broadcast", "sweep"]) {
        updateMatchStats()
        atomicState.status = "stopped"
        atomicState.phase = "Stopped"
        atomicState.curatedReady = true
    }
    // Previously left status polling disabled until manually reconfigured, since this used to be
    // a bare unschedule() that also cancelled the polling job - re-arm it here, matching
    // finishLocator()'s existing behaviour.
    configureStatusPolling(false)
}

void clearAllData() {
    stopLocator()
    clearChildSelectionSettings()
    atomicState.records = [:]
    atomicState.byIp = [:]
    atomicState.cloudLights = [:]
    atomicState.expectedIds = [:]
    saveCuratedRows([:])
    atomicState.stats = emptyStats()
    atomicState.status = "idle"
    atomicState.phase = "All discovery data cleared."
    atomicState.cloudStatus = "not tested"
    atomicState.curatedReady = true
    atomicState.runLanAfterCloud = false
    atomicState.childCreateResult = ""
    atomicState.discoveredRenameResult = ""
    atomicState.statusPollingResult = ""
    atomicState.firmwareCheckResult = ""
    atomicState.wifiCheckResult = ""
    atomicState.backgroundMaintenanceResult = ""
    atomicState.rowRemovalResult = ""
    atomicState.recentRowRemovals = [:]
    // A pending firmware/WiFi resend timer references curatedRows via *CheckedAt comparisons -
    // if it fires after rows are quickly repopulated, it would apply an old check cycle's
    // "hasn't responded yet" comparison to the new table. Cancel both and reset their timestamps.
    try { unschedule("resendFirmwareCheck") } catch (Throwable t) { log.debug "unschedule(resendFirmwareCheck) failed: ${t.message}" }
    try { unschedule("resendWifiCheck") } catch (Throwable t) { log.debug "unschedule(resendWifiCheck) failed: ${t.message}" }
    atomicState.firmwareCheckStartedAt = 0L
    atomicState.wifiCheckStartedAt = 0L
    try { app.removeSetting("selectedChildUids") } catch (Throwable t) { log.debug "app.removeSetting(...) failed: ${t.message}" }
    state.sweepQueue = []
}

Boolean allExpectedFound() {
    if ((atomicState.discoveryMode ?: "cloud-led") == "lan-only") return false
    Integer expected = expectedCloudLanDiscoveryCount()
    if (expected <= 0) return false
    return discoveredCloudLanCount() >= expected
}

Integer expectedCloudLanDiscoveryCount() {
    Map curated = atomicState.curatedRows ?: [:]
    if (!curated) return 0
    // Cloud-led discovery should stop when all discoverable cloud-backed rows have LAN details.
    // Offline cloud rows are excluded because they cannot reliably answer LAN probes, and so are
    // rows mergeCloudIntoCurated() has flagged as no longer present in Cloud at all. LAN-only rows
    // are excluded too - cloudUidForRow() can't tell a real Cloud ID from a LAN MAC repurposed as one
    // by mergeLanOnlyIntoCurated(), so row.origin is the actual signal for "genuinely cloud-backed".
    return curated.values().findAll { item ->
        Map row = item as Map
        return cloudUidForRow(row) && row.connected != false && row.origin != "lan-only" && row.cloudMissing != true
    }.size() as Integer
}

Integer discoveredCloudLanCount() {
    Map curated = atomicState.curatedRows ?: [:]
    if (!curated) return 0
    return curated.values().findAll { item ->
        Map row = item as Map
        return cloudUidForRow(row) && row.connected != false && row.origin != "lan-only" && row.cloudMissing != true && ((row.ip ?: '').toString().trim())
    }.size() as Integer
}

Integer curatedRowCount() {
    return (atomicState.curatedRows ?: [:]).size() as Integer
}

Integer curatedWithIpCount() {
    Map curated = atomicState.curatedRows ?: [:]
    if (!curated) return 0
    return curated.values().findAll { row -> ((row as Map).ip ?: '').toString().trim() }.size() as Integer
}

void updateMatchStats() {
    Map curated = atomicState.curatedRows ?: [:]
    Map records = atomicState.records ?: [:]

    Integer matched = discoveredCloudLanCount()

    Integer lanOnly = 0
    records.each { mac, dev ->
        Map match = findCuratedMatchForLanUid(mac.toString(), curated)
        if (!match) lanOnly++
    }

    Map stats = atomicState.stats ?: emptyStats()
    stats.expected = expectedCloudLanDiscoveryCount() ?: curated.size()
    stats.matched = matched
    stats.missing = Math.max(0, ((stats.expected ?: 0) as Integer) - matched)
    stats.lanOnly = lanOnly
    atomicState.stats = stats
}

// ---------------- Cloud model ----------------

Map flattenCloudLight(Map item) {
    Map group = item?.group instanceof Map ? item.group as Map : [:]
    Map locationMap = item?.location instanceof Map ? item.location as Map : [:]
    Map product = item?.product instanceof Map ? item.product as Map : [:]
    Map caps = product?.capabilities instanceof Map ? product.capabilities as Map : [:]
    Map color = item?.color instanceof Map ? item.color as Map : [:]

    [
        id: item?.id,
        uuid: item?.uuid,
        label: item?.label,
        connected: item?.connected,
        power: item?.power,
        brightness: item?.brightness,
        kelvin: color?.kelvin,
        effect: item?.effect,
        groupId: group?.id,
        groupName: group?.name,
        locationId: locationMap?.id,
        locationName: locationMap?.name,
        productName: product?.name,
        productIdentifier: product?.identifier,
        productCompany: product?.company,
        hasColor: caps?.has_color,
        hasVariableColorTemp: caps?.has_variable_color_temp,
        hasIr: caps?.has_ir,
        hasChain: caps?.has_chain,
        hasMatrix: caps?.has_matrix,
        hasMultizone: caps?.has_multizone,
        minKelvin: caps?.min_kelvin,
        maxKelvin: caps?.max_kelvin,
        lastSeenCloud: item?.last_seen,
        secondsSinceSeen: item?.seconds_since_seen
    ]
}

// ---------------- Status from the LIFX Cloud (1.6.14) ----------------

// A light that changed in Hubitat this recently is left alone: the cloud may not have caught up with
// a command that is still on its way to the bulb.
@Field static final Long CLOUD_STATUS_SETTLE_MS = 45000L
// The last check's result for the app's page. Kept in memory, not in state: writing state every
// minute would cost a state round trip each time for a line of text.
@Field static volatile String cloudStatusNote = ""
// Per child DNI: the cloud's last state for that light, so a quiet minute touches no device at all,
// and the cloud id each child matches, worked out once instead of reading every child every minute.
@Field static java.util.concurrent.ConcurrentHashMap<String, String> cloudSeen = new java.util.concurrent.ConcurrentHashMap<String, String>()
@Field static java.util.concurrent.ConcurrentHashMap<String, String> cloudIdByDni = new java.util.concurrent.ConcurrentHashMap<String, String>()
@Field static volatile Long cloudIdsBuiltAt = 0L

Boolean cloudStatusEnabled() {
    if (!configuredLifxCloudToken()) return false
    def v = settings?.lifxCloudStatusEnabled
    return v == null || v == true || v?.toString() == "true"
}

void configureCloudStatus() {
    cloudIdByDni.clear()
    cloudSeen.clear()
    try { unschedule("pollCloudStatus") } catch (Throwable t) { log.debug "unschedule(pollCloudStatus) failed: ${t.message}" }
    if (!cloudStatusEnabled()) { cloudStatusNote = "Off."; return }
    try { runEvery1Minute("pollCloudStatus") } catch (Throwable t) { log.warn "Could not schedule the LIFX Cloud status check: ${t.message}" }
}

// One asynchronous GET for every light; the hub is not held while LIFX answers.
@SuppressWarnings("unused")
void pollCloudStatus() {
    if (settings?.traceLogging) log.debug "TRACE pollCloudStatus ${traceState()}"
    String token = configuredLifxCloudToken()
    if (!token || !cloudStatusEnabled()) {
        try { unschedule("pollCloudStatus") } catch (Throwable t) { log.debug "unschedule(pollCloudStatus) failed: ${t.message}" }
        return
    }
    try {
        asynchttpGet("cloudStatusResponse", [
            uri: "https://api.lifx.com",
            path: "/v1/lights/all",
            headers: ["Authorization": "Bearer ${token}", "Accept": "application/json"],
            contentType: "application/json",
            timeout: 15
        ])
    } catch (Throwable t) {
        cloudStatusNote = "Last check could not be sent: ${html(safeMessage(t.message))}"
    }
}

@SuppressWarnings("unused")
void cloudStatusResponse(resp, data) {
    String at = new Date().format("HH:mm:ss", location.timeZone)
    Integer code = 0
    try { code = resp?.status as Integer } catch (Throwable t) { log.debug "cloud status code failed: ${t.message}" }
    if (code != 200) {
        String why = code == 429 ? " (rate limited)" : (code == 401 || code == 403) ? " (check the token)" : ""
        cloudStatusNote = "Last check ${at}: the LIFX Cloud answered ${code}${why}."
        return
    }
    List lights = []
    try { def j = resp.getJson(); if (j instanceof List) lights = j as List } catch (Throwable t) {
        cloudStatusNote = "Last check ${at}: the LIFX Cloud's answer could not be read."
        return
    }
    Map byId = [:]
    lights.each { item ->
        if (!(item instanceof Map) || item.connected != true) return
        String id = normaliseCloudId(item.id)
        if (id) byId[id] = item
    }
    Long nowMs = now()
    if (cloudIdByDni.isEmpty() || nowMs - (cloudIdsBuiltAt ?: 0L) > 3600000L) buildCloudIds(byId, nowMs)
    Integer updated = 0
    Integer changedInCloud = 0
    cloudIdByDni.each { String dni, String cloudId ->
        Map item = byId[cloudId] as Map
        if (!item) return
        Map color = item.color instanceof Map ? item.color as Map : [:]
        String seen = "${item.power}|${item.brightness}|${color.hue}|${color.saturation}|${color.kelvin}"
        if (cloudSeen[dni] == seen) return
        changedInCloud++
        def child = getChildDevice(dni)
        if (!child) return
        // Not recorded while Hubitat itself changed the light moments ago, so the next minute looks again.
        if (changedWithin(child, nowMs)) return
        if (applyCloudState(child, item)) updated++
        cloudSeen[dni] = seen
    }
    cloudStatusNote = "Last check ${at}: ${cloudIdByDni.size()} lights followed, ${changedInCloud} changed in the cloud, ${updated} updated here."
}

private void buildCloudIds(Map byId, Long nowMs) {
    cloudIdByDni.clear()
    cloudSeen.clear()
    (getChildDevices() ?: []).each { child ->
        if (!isManagedLifxLightChild(child)) return
        String cloudId = cloudIdForChild(child, byId)
        String dni = ""
        try { dni = child.deviceNetworkId?.toString() ?: "" } catch (Throwable t) { log.debug "dni failed: ${t.message}" }
        if (cloudId && dni) cloudIdByDni[dni] = cloudId
    }
    cloudIdsBuiltAt = nowMs
}

private String cloudIdForChild(child, Map byId) {
    for (String key in ["cloudUid", "controlUid", "lanUid", "uid"]) {
        String id = normaliseCloudId(childDataValue(child, key))
        if (id && byId[id]) return id
    }
    String dni = ""
    try { dni = child.deviceNetworkId?.toString() ?: "" } catch (Throwable t) { log.debug "dni failed: ${t.message}" }
    String fromDni = normaliseCloudId(dni.replaceFirst("lifx-curated-", ""))
    return (fromDni && byId[fromDni]) ? fromDni : null
}

private Boolean changedWithin(child, Long nowMs) {
    for (String attr in ["switch", "level"]) {
        try {
            def st = child.currentState(attr)
            if (st?.date && nowMs - (st.date.time as Long) < CLOUD_STATUS_SETTLE_MS) return true
        } catch (Throwable t) { log.debug "currentState(${attr}) failed: ${t.message}" }
    }
    return false
}

private Integer currentInt(child, String attr) {
    try {
        def v = child.currentValue(attr)
        return v == null ? null : new BigDecimal(v.toString()).setScale(0, BigDecimal.ROUND_HALF_UP).intValue()
    } catch (Throwable t) { return null }
}

private Boolean differs(child, String attr, Integer value, Integer tolerance) {
    Integer cur = currentInt(child, attr)
    return cur == null || Math.abs(cur - value) > tolerance
}

private Integer roundTo(value, BigDecimal factor) {
    try { return (new BigDecimal(value.toString()) * factor).setScale(0, BigDecimal.ROUND_HALF_UP).intValue() } catch (Throwable t) { return 0 }
}

// Sends an event only for what differs from Hubitat's current value; returns whether anything did.
private Boolean applyCloudState(child, Map item) {
    Boolean any = false
    String switchBefore = childSwitchValue(child)
    String switchNow = item.power?.toString() == "on" ? "on" : "off"
    if (switchNow != switchBefore) {
        child.sendEvent(name: "switch", value: switchNow, descriptionText: "${child.displayName} was turned ${switchNow} outside Hubitat (LIFX Cloud)")
        reconcileIfSwitchChanged(switchBefore, switchNow)
        any = true
    }
    Integer level = roundTo(item.brightness ?: 0, 100G)
    if (differs(child, "level", level, 1)) { child.sendEvent(name: "level", value: level, unit: "%"); any = true }

    Map color = item.color instanceof Map ? item.color as Map : [:]
    Boolean colourCapable = false
    Boolean ctCapable = false
    try { colourCapable = child.hasCommand("setColor") } catch (Throwable t) { log.debug "hasCommand failed: ${t.message}" }
    try { ctCapable = child.hasCommand("setColorTemperature") } catch (Throwable t) { log.debug "hasCommand failed: ${t.message}" }
    Integer hue100 = roundTo(color.hue ?: 0, 1G / 3.6G)
    Integer sat100 = roundTo(color.saturation ?: 0, 100G)
    Integer kelvin = safeInt(color.kelvin) ?: 0
    Boolean colourChanged = false
    if (colourCapable) {
        if (differs(child, "hue", hue100, 1)) { child.sendEvent(name: "hue", value: hue100); colourChanged = true }
        if (differs(child, "saturation", sat100, 1)) { child.sendEvent(name: "saturation", value: sat100); colourChanged = true }
    }
    if (ctCapable && kelvin > 0 && differs(child, "colorTemperature", kelvin, 49)) {
        child.sendEvent(name: "colorTemperature", value: kelvin, unit: "K"); colourChanged = true
    }
    if (colourCapable && colourChanged) {
        child.sendEvent(name: "colorMode", value: sat100 > 0 ? "RGB" : "CT")
        child.sendEvent(name: "colorName", value: deriveColorName(hue100, sat100, kelvin ?: 3500))
    }
    return any || colourChanged
}

String normaliseCloudId(value) {
    if (!value) return ""
    String s = value.toString().replaceAll("[^0-9A-Fa-f]", "").toLowerCase()
    if (s.size() == 12) return s
    if (s.size() > 12) return s.substring(s.size() - 12)
    return s
}

// ---------------- LIFX response parser ----------------

@SuppressWarnings("unused")
def parseLifx(response) {
    if (settings?.traceLogging) log.debug "TRACE parseLifx ${traceState()}"
    Map parsed = parseLifxResponse(response)
    if (!parsed || parsed.error) {
        Map stats = atomicState.stats ?: emptyStats()
        stats.errors = ((stats.errors ?: 0) as Integer) + 1
        atomicState.stats = stats
        return
    }

    String ip = parsed.ip
    // Hubitat's response description can expose two related identifiers:
    // 1) params.mac/sourceMac: the Wi-Fi/LAN interface MAC, often Cloud UID + 1
    // 2) LIFX header target: the protocol target/serial, usually the Cloud UID
    // Use sourceMac for LAN matching, but keep protocolTargetUid for child command packets.
    String sourceMac = normaliseMac(parsed.sourceMac ?: parsed.mac ?: parsed.target)
    String protocolTargetUid = normaliseMac(parsed.target ?: parsed.protocolTarget ?: parsed.mac)
    String mac = sourceMac
    if (!ip || !mac || mac == "000000000000") return
    if (!protocolTargetUid || protocolTargetUid == "000000000000") protocolTargetUid = mac

    atomicState.lastResponse = now()

    Map records = atomicState.records ?: [:]
    Map byIp = atomicState.byIp ?: [:]
    Map expected = atomicState.expectedIds ?: [:]
    Map curated = atomicState.curatedRows ?: [:]

    Map dev = (records[mac] ?: [:]) as Map
    dev.ip = ip
    // Only default to LIFX_PORT when no real port has been learned yet - a prior STATE_SERVICE
    // response (see that case below) may have already recorded the device's actual advertised
    // port, and every other LAN response for this device shouldn't clobber it back to the default.
    dev.port = dev.port ?: LIFX_PORT
    dev.mac = mac
    dev.sourceMac = sourceMac
    dev.target = protocolTargetUid
    dev.protocolTargetUid = protocolTargetUid
    dev.controlUid = protocolTargetUid
    dev.firstSeen = dev.firstSeen ?: now()
    dev.lastSeen = now()
    dev.rawTypes = ((dev.rawTypes ?: []) + [parsed.type]).unique()
    dev.payloadHex = parsed.payloadHex ?: dev.payloadHex

    Map cloudMatch = findCuratedMatchForLanUid(mac, curated)
    Map c = cloudMatch?.curated as Map
    dev.expectedFromCloud = cloudMatch != null
    dev.cloudMatchType = cloudMatch?.matchType ?: ""

    if (c) {
        dev.cloudMatched = true
        dev.cloudId = c.id
        dev.cloudUid = c.id
        dev.lanUid = mac
        dev.controlUid = protocolTargetUid
        dev.protocolTargetUid = protocolTargetUid
        dev.cloudUuid = c.uuid
        dev.cloudLabel = c.label
        dev.cloudGroup = c.groupName
        dev.cloudLocation = c.locationName
        dev.cloudConnected = c.connected
        dev.cloudProductName = c.productName
        dev.cloudProductIdentifier = c.productIdentifier
        dev.cloudHasColor = c.hasColor
        dev.cloudHasVariableColorTemp = c.hasVariableColorTemp
        dev.cloudHasIr = c.hasIr
        dev.cloudHasChain = c.hasChain
        dev.cloudHasMatrix = c.hasMatrix
        dev.cloudHasMultizone = c.hasMultizone
        dev.cloudMinKelvin = c.minKelvin
        dev.cloudMaxKelvin = c.maxKelvin
        dev.baseCapability = cloudCapability(c)
        dev.driverMode = cloudDriverMode(c)
    } else {
        dev.cloudMatched = false
        dev.lanUid = mac
        dev.controlUid = protocolTargetUid
        dev.protocolTargetUid = protocolTargetUid
    }

    Map stats = atomicState.stats ?: emptyStats()
    stats.rawResponses = ((stats.rawResponses ?: 0) as Integer) + 1

    switch (parsed.type as Integer) {
        case LIFX_MSG.STATE_SERVICE:
            stats.service = ((stats.service ?: 0) as Integer) + 1
            Map service = parseStateServicePayload(parsed.payloadHex)
            // service 1 == UDP per the LIFX LAN protocol; only trust a genuinely advertised UDP
            // port. Every real LIFX device advertises 56700 in practice, but this stops a bogus
            // or non-UDP-service payload from redirecting future packets to the wrong port.
            if (service.service == 1 && service.port != null && service.port > 0) {
                dev.port = service.port
            }
            break
        case LIFX_MSG.STATE_VERSION:
            Map version = parseStateVersion(parsed.payloadHex)
            dev.vendor = version.vendor ?: dev.vendor
            dev.product = version.product ?: dev.product
            dev.version = version.version ?: dev.version
            if (!dev.baseCapability) dev.baseCapability = capabilityForProduct(dev.product)
            if (!dev.driverMode) dev.driverMode = driverModeForProduct(dev.product)
            if (c) {
                c.lanProduct = dev.product ?: c.lanProduct
                c.status = c.status ?: "LAN found - ${cloudMatch?.matchType ?: ''}"
            } else {
                // Only chase group/location/label over LAN when there's no cloud match to supply
                // them already - this chain used to fire unconditionally for every responding
                // device, adding 3 unthrottled extra round-trips each and badly backing up the
                // hub's outbound command queue during a normal cloud-led discovery run.
                sendLifx(ip, LIFX_MSG.GET_GROUP)
            }
            stats.version = ((stats.version ?: 0) as Integer) + 1
            break
        case LIFX_MSG.STATE_HOST_FIRMWARE:
            // Only sent in response to the manual Check firmware button, not automatic discovery -
            // reuses the same cloud-matched write-back path as STATE_VERSION above.
            Map fw = parseFirmwarePayload(parsed.payloadHex)
            if (c) {
                c.firmwareVersion = fw.version ?: c.firmwareVersion
                c.firmwareBuild = fw.build ?: c.firmwareBuild
                c.firmwareCheckedAt = now()
                // Every driver already declares hostFirmware/hostFirmwareBuild attributes and
                // reads them back from device data on initialize() - only this write-back was
                // missing, leaving those fields permanently blank on the installed device.
                def firmwareChild = getChildDevice(childDniForRow(c))
                if (firmwareChild) {
                    try {
                        if (fw.version) {
                            firmwareChild.updateDataValue('hostFirmware', fw.version.toString())
                            firmwareChild.sendEvent(name: 'hostFirmware', value: fw.version)
                        }
                        if (fw.build) {
                            firmwareChild.updateDataValue('hostFirmwareBuild', fw.build.toString())
                            firmwareChild.sendEvent(name: 'hostFirmwareBuild', value: fw.build.toString())
                        }
                    } catch (Throwable t) { log.debug "firmware child data update failed: ${t.message}" }
                }
            }
            break
        case LIFX_MSG.STATE_WIFI_INFO:
            // Only sent in response to the manual Check WiFi signal button - reuses the same
            // cloud-matched write-back path as STATE_HOST_FIRMWARE above.
            Map wifi = parseWifiInfoPayload(parsed.payloadHex)
            if (c && wifi.rssi != null) {
                c.wifiRssi = wifi.rssi
                c.wifiRssiKind = wifi.kind
                c.wifiCheckedAt = now()
                def wifiChild = getChildDevice(childDniForRow(c))
                if (wifiChild) {
                    try {
                        wifiChild.updateDataValue('rssi', wifi.rssi.toString())
                        // Only a genuine dBm reading gets the dBm unit label - the alternate
                        // positive-value quality-band encoding is a different scale entirely.
                        if (wifi.kind == "dbm") {
                            wifiChild.sendEvent(name: 'rssi', value: wifi.rssi, unit: 'dBm')
                        } else {
                            wifiChild.sendEvent(name: 'rssi', value: wifi.rssi)
                        }
                    } catch (Throwable t) { log.debug "wifi child data update failed: ${t.message}" }
                }
            } else if (c && wifi.noSignal) {
                // A real check was performed and returned the "no signal" sentinel - still mark
                // it as checked so the row doesn't look untested, just don't publish a bogus value.
                c.wifiCheckedAt = now()
            }
            break
        case LIFX_MSG.STATE_GROUP:
            Map groupData = parseLabelPayload(parsed.payloadHex)
            if (groupData.label) dev.group = groupData.label
            sendLifx(ip, LIFX_MSG.GET_LOCATION)
            break
        case LIFX_MSG.STATE_LOCATION:
            Map locationData = parseLabelPayload(parsed.payloadHex)
            if (locationData.label) dev.location = locationData.label
            sendLifx(ip, LIFX_MSG.GET_LABEL)
            break
        case LIFX_MSG.STATE_LABEL:
            String label = decodeLabel(parsed.payloadHex)
            if (label) dev.label = officialDeviceName(label)
            break
    }

    // A LAN response that matches no cloud row at all - not just "not yet disambiguated" (see the
    // "ambiguous" matchType above) - means this device has no cloud presence, whether because the
    // whole fleet is in lan-only mode or, just as validly, because this one device was removed from
    // (or never added to) LIFX Cloud while the rest of the fleet's cloud connectivity is fine. Either
    // way it should still be trackable and creatable, not silently dropped to a diagnostics-only row.
    if (!c && cloudMatch?.matchType != "ambiguous") {
        mergeLanOnlyIntoCurated(dev)
    }


    if (c) {
        String cloudId = cloudMatch.cloudId?.toString() ?: c.id?.toString()
        if (cloudId) {
            c.ip = ip
            c.port = dev.port
            // Once a row has an installed child device, its lanUid is already the DNI this app
            // committed to (lifx-curated-<lanUid>) - overwriting it here would silently orphan
            // the row from its real installed device the next time a response happens to report
            // the LIFX identity's other flavour (see findCuratedMatchForLanUid() for why a device
            // can report two different values). Record the alternate flavour separately instead,
            // so future responses using either flavour still match this row without ever changing
            // which DNI it resolves to. Before installation there's no DNI to protect yet, so the
            // row is free to keep refining its lanUid as discovery narrows in on the best match.
            Boolean hasInstalledChild = getChildDevice(childDniForRow(c)) != null
            if (!hasInstalledChild) {
                c.lanUid = mac
            } else if (normalisedUid(c.lanUid) != normalisedUid(mac)) {
                c.lanUidAlt = mac
            }
            c.protocolTargetUid = protocolTargetUid
            c.controlUid = protocolTargetUid
            c.cloudMatchType = cloudMatch.matchType ?: ""
            c.lanLastSeen = now()
            c.status = "LAN found - ${c.cloudMatchType}${mac && mac != cloudId ? ' - LAN UID ' + mac : ''}${protocolTargetUid && protocolTargetUid != mac ? ' - target ' + protocolTargetUid : ''}"
            if (dev.product) c.lanProduct = dev.product
            curated[cloudId] = c
            saveCuratedRows(curated)
        }
    }

    records[mac] = dev
    byIp[ip] = mac
    atomicState.records = records
    atomicState.byIp = byIp
    atomicState.stats = stats

    if ((atomicState.status ?: "") in ["broadcast", "sweep"] && allExpectedFound()) {
        Map curatedSnapshot = atomicState.curatedRows ?: [:]
        List<String> snapshotDump = curatedSnapshot.values()
            .collect { it as Map }
            .collect { r -> "${r.id ?: r.uid}:${r.label ?: '?'}:connected=${r.connected}:ip=${(r.ip ?: '').toString() ?: 'NONE'}".toString() }
        log.debug "finishLocator triggered from parseLifx() by response from mac=${mac} ip=${ip}. expected=${expectedCloudLanDiscoveryCount()}, found=${discoveredCloudLanCount()}, savedRowCount=${curatedSnapshot.size()}. Full snapshot: ${snapshotDump}"
        finishLocator("Discovery completed - all expected cloud devices have LAN IPs")
    } else {
        updateMatchStats()
    }
}

Map parseLifxResponse(response) {
    if (settings?.traceLogging) log.debug "TRACE parseLifxResponse ${traceState()}"
    try {
        Map params = parseDeviceParams(response.description)
        String payloadHex = params.payload ?: ""
        if (!payloadHex || payloadHex.size() < 72) return [error: "shortPayload"]
        Integer msgType = leU16(payloadHex, 64)
        String targetFromHeader = normaliseMac(payloadHex.substring(16, 28).toLowerCase())
        String sourceMac = normaliseMac(params.mac)
        String mac = normaliseMac(sourceMac ?: targetFromHeader)
        String ip = hexToIp(params.ip)
        return [
            type: msgType,
            target: targetFromHeader,
            protocolTarget: targetFromHeader,
            sourceMac: sourceMac,
            mac: mac,
            ip: ip,
            payloadHex: payloadHex.size() > 72 ? payloadHex.substring(72) : ""
        ]
    } catch (Throwable t) {
        return [error: t.message]
    }
}

Map parseDeviceParams(String description) {
    Map out = [:]
    description?.findAll(~/(\w+):([0-9A-Fa-f]+)/) { match -> out[match[1]] = match[2] }
    return out
}

Map parseStateVersion(String payloadHex) {
    if (!payloadHex || payloadHex.size() < 24) return [:]
    [vendor: leU32(payloadHex, 0), product: leU32(payloadHex, 8), version: leU32(payloadHex, 16)]
}

Map parseStateServicePayload(String payloadHex) {
    // STATE_SERVICE payload: service(u8) + port(u32).
    if (!payloadHex || payloadHex.size() < 10) return [:]
    Integer service = Integer.parseInt(payloadHex.substring(0, 2), 16)
    Long port = leU32(payloadHex, 2)
    return [service: service, port: port]
}

Map parseFirmwarePayload(String payloadHex) {
    // STATE_HOST_FIRMWARE payload: build(u64) + reserved(u64) + minor(u16) + major(u16).
    if (!payloadHex || payloadHex.size() < 40) return [:]
    Long build = leU64(payloadHex, 0)
    Integer minor = leU16(payloadHex, 32)
    Integer major = leU16(payloadHex, 36)
    return [build: build, major: major, minor: minor, version: "${major}.${minor}".toString()]
}

Map parseWifiInfoPayload(String payloadHex) {
    // STATE_WIFI_INFO payload: signal(float32) + tx(u32) + rx(u32) + reserved(i16). Only signal
    // is used - it's a raw linear value, not already in dBm, hence the log10 conversion below
    // (the same conversion community LIFX drivers use for this same field, and the officially
    // documented LIFX conversion - see lan.developer.lifx.com/docs/information-messages).
    if (!payloadHex || payloadHex.size() < 8) return [:]
    Float signal = leFloat32(payloadHex, 0)
    if (signal == null || signal <= 0f) return [:]
    Integer value = Math.floor(10 * Math.log10(signal) + 0.5).toInteger()
    // LIFX documents three distinct bands for this converted value: negative = a genuine dBm
    // reading (the normal case), exactly 200 = an explicit "no signal" sentinel (not a real
    // reading), and small positive values (roughly 4-16+) = an alternate quality-band encoding
    // some LIFX generations use instead of dBm - must never be displayed/labelled as dBm.
    if (value == 200) return [rssi: null, noSignal: true]
    if (value < 0) return [rssi: value, kind: "dbm"]
    return [rssi: value, kind: "quality"]
}



Map parseLabelPayload(String payloadHex) {
    if (!payloadHex || payloadHex.size() < 96) return [:]
    return [label: officialDeviceName(decodeLabel(payloadHex.substring(32)))]
}

String decodeLabel(String payloadHex) {
    try {
        String labelHex = (payloadHex ?: "").take(64)
        byte[] bytes = hexToBytes(labelHex) as byte[]
        return new String(bytes, "UTF-8").replaceAll("\u0000", "").trim()
    } catch (Throwable t) {
        log.debug "decodeLabel() failed: ${t.message}"
        return ""
    }
}

String officialDeviceName(String label) {
    if (!label) return ""
    return label.toString().replaceAll("[\u0000-\u001F]", "").trim()
}

void mergeLanOnlyIntoCurated(Map dev) {
    if (!dev?.mac) return
    Map curated = atomicState.curatedRows ?: [:]
    String uid = normalisedUid(dev.mac)
    if (!uid) return
    Map row = (curated[uid] ?: [:]) as Map
    row.id = uid
    row.uid = uid
    // Only mark as lan-only on first creation - never downgrade a row mergeCloudIntoCurated() has
    // already marked "cloud" (see that function's comment on why this field exists).
    row.origin = row.origin ?: "lan-only"
    row.label = dev.label ?: row.label ?: "LIFX ${uid}"
    row.ip = dev.ip ?: row.ip
    row.port = dev.port ?: LIFX_PORT
    row.lanUid = uid
    row.controlUid = normalisedUid(dev.controlUid ?: dev.protocolTargetUid ?: dev.target ?: uid)
    row.protocolTargetUid = row.controlUid
    row.groupName = dev.group ?: row.groupName ?: ""
    row.locationName = dev.location ?: row.locationName ?: ""
    row.lanProduct = dev.product ?: row.lanProduct
    row.productName = row.productName ?: (dev.product ? "LAN product ${dev.product}" : "")
    row.capability = dev.baseCapability ?: capabilityForProduct(dev.product)
    row.driverMode = dev.driverMode ?: driverModeForProduct(dev.product)
    row.connected = row.connected
    row.lanLastSeen = now()
    row.status = "LAN discovered - no cloud match (cloud unavailable, or this device has no cloud presence)"
    curated[uid] = row
    saveCuratedRows(curated)
}


// ---------------- Child device creation and local control ----------------

List<Map> childCreationRows() {
    Map curated = atomicState.curatedRows ?: [:]
    if (!curated) return []
    return curated.values()
        .collect { it as Map }
        .findAll { rowReadyForChild(it as Map) }
        .sort { a, b ->
            Integer cmp = compareByIp((a as Map).ip as String, (b as Map).ip as String)
            if (cmp != 0) return cmp
            return compareUid((a as Map).id ?: (a as Map).uid ?: (a as Map).lanUid, (b as Map).id ?: (b as Map).uid ?: (b as Map).lanUid)
        }
}

String driverDisplayName(String driverName) {
    return normaliseDriverDisplayName(driverName)
}

Map childCreationOptions() {
    Map options = [:]
    childCreationRows().each { item ->
        Map row = item as Map
        String uid = normalisedUid(row.id ?: row.uid ?: row.lanUid)
        if (!uid) return
        def child = getChildDevice(childDniForRow(row))
        String driver = driverTypeForRow(row)
        String driverDisplay = driverDisplayName(driver)
        String currentDriver = installedDriverName(child)
        String currentDriverDisplay = driverDisplayName(currentDriver)
        Boolean ipChanged = rowHasInstalledIpChange(row)
        String installed = child ? (currentDriver && !driverNamesEquivalent(currentDriver, driver) ? "installed as ${currentDriverDisplay}; expected ${driverDisplay}" : "installed") : "<span style='color:#cc6600;font-weight:bold'>not installed</span>"
        String label = html(childLabelForRow(row))
        String ip = (row.ip ?: "no IP").toString()
        String note = ipChanged ? " - <span style='color:#cc0000;font-weight:bold'>Update required due to IP address change</span>" : ""
        options[uid] = "${label} - ${ip} - ${driverDisplay} - ${installed}${note}".toString()
    }
    return options
}

Map childCreationRowsByUid() {
    Map out = [:]
    childCreationRows().each { item ->
        Map row = item as Map
        String uid = normalisedUid(row.id ?: row.uid ?: row.lanUid)
        if (uid) out[uid] = row
    }
    return out
}

Boolean rowHasInstalledIpChange(Map row) {
    if (!rowReadyForChild(row)) return false
    def child = getChildDevice(childDniForRow(row))
    if (!child) return false
    String newIp = (row.ip ?: "").toString().trim()
    String oldIp = ""
    try { oldIp = (child.getDataValue('ip') ?: "").toString().trim() } catch (Throwable t) { log.debug "oldIp assignment failed: ${t.message}" }
    return oldIp && newIp && oldIp != newIp
}

Boolean childSelectDefault(String uidValue) {
    String uid = normalisedUid(uidValue)
    Map row = childCreationRowsByUid()[uid] as Map
    return rowHasInstalledIpChange(row)
}

String childCreationActionHtml() {
    return "Tick one or more devices. Each tick is saved immediately, then click Create / update selected child devices. Use the all-listed button only when you intentionally want every listed device created or updated. The LIFX MASTER SWITCH appears at the bottom of this list and is enabled by default as the aggregate control device."
}

String masterSwitchSelectSettingName() {
    return "selectMasterSwitch"
}

String masterSwitchListEntryTitle() {
    String status = getChildDevice(fastGroupDni()) ? "installed" : "not installed"
    String displayName = html(fastGroupLabel())
    return "${displayName} - provides overall control of all the above LIFX lights - ${status}".toString()
}

Boolean isMasterSwitchSelected() {
    String settingName = masterSwitchSelectSettingName()
    try {
        def value = settings[settingName]
        if (value == null) return true
        return truthy(value)
    } catch (Throwable t) { log.debug "isMasterSwitchSelected() settings lookup failed: ${t.message}" }
    try {
        def value = this."${settingName}"
        if (value == null) return true
        return truthy(value)
    } catch (Throwable t) { log.debug "isMasterSwitchSelected() property lookup failed: ${t.message}" }
    return true
}

String childSelectSettingName(String uidValue) {
    String uid = normalisedUid(uidValue)
    return uid ? "selectChild_${uid}".toString() : "selectChild_invalid"
}

Boolean isChildUidSelected(String uidValue) {
    String settingName = childSelectSettingName(uidValue)
    try { return truthy(settings[settingName]) } catch (Throwable t) { log.debug "truthy(...) failed: ${t.message}" }
    try { return truthy(this."${settingName}") } catch (Throwable t) { log.debug "truthy(...) failed: ${t.message}" }
    return false
}

List selectedChildUidsFromCheckboxes() {
    Map options = childCreationOptions()
    List selected = []
    options?.keySet()?.each { uid ->
        if (isChildUidSelected(uid.toString())) selected << uid.toString()
    }
    return selected.unique()
}

void clearChildSelectionSettings() {
    try {
        childCreationOptions()?.keySet()?.each { uid ->
            try { app.removeSetting(childSelectSettingName(uid.toString())) } catch (Throwable t) { log.debug "removeSetting(selectChild) failed: ${t.message}" }
        }
    } catch (Throwable t) { log.debug "clearChildSelectionSettings() failed: ${t.message}" }
}


String discoveredLightRenameSettingName(String uidValue) {
    String uid = normalisedUid(uidValue)
    String safe = (uid ?: "").replaceAll("[^A-Za-z0-9_]", "_")
    return safe ? "renameDiscovered_${safe}".toString() : "renameDiscovered_invalid"
}

String discoveredLightRenameSettingValue(String uidValue) {
    String settingName = discoveredLightRenameSettingName(uidValue)
    String value = ""
    try { value = (settings[settingName] ?: "").toString().trim() } catch (Throwable t) { log.debug "value assignment failed: ${t.message}" }
    if (!value) {
        try { value = (this."${settingName}" ?: "").toString().trim() } catch (Throwable t) { log.debug "value assignment failed: ${t.message}" }
    }
    if (value.equalsIgnoreCase("Optional alternative local name")) return ""
    return value
}

// Shared between the explicit "Apply local names" action and createOrUpdateChildDevicesForUids(),
// so a rename typed into the field but never explicitly applied still takes effect when the
// device is created/updated, rather than silently falling back to the detected name. Caller is
// responsible for validating newName (non-blank, length) before calling this.
private void applyRenameToRow(Map row, String uid, String newName) {
    row.customLabel = newName
    row.localLabel = newName
    try { app.updateSetting(discoveredLightRenameSettingName(uid), [type: "text", value: ""]) } catch (Throwable t) { log.debug "app.updateSetting(...) failed: ${t.message}" }
}

void renameDiscoveredLightsFromSettings() {
    Map curated = atomicState.curatedRows ?: [:]
    if (!curated) {
        atomicState.discoveredRenameResult = "No discovered lights found to rename. Run Discovery first."
        return
    }

    List renamed = []
    List skipped = []
    List failed = []

    childCreationRows().each { item ->
        Map row = item as Map
        String uid = normalisedUid(row.id ?: row.uid ?: row.lanUid)
        if (!uid) return

        String newName = discoveredLightRenameSettingValue(uid)
        if (!newName) return

        if (newName.size() > 80) {
            skipped << "${html(row.label ?: uid)}: name is too long; keep it under 80 characters."
            return
        }

        try {
            String oldDisplay = childLabelForRow(row)
            applyRenameToRow(row, uid, newName)
            row.childStatus = row.childDni ? "Local name updated" : "Local name set"
            curated[row.id ?: row.uid ?: uid] = row

            def existing = getChildDevice(childDniForRow(row))
            if (existing) {
                try { existing.setLabel(childLabelForRow(row)) } catch (Throwable t) { log.debug "existing.setLabel(...) failed: ${t.message}" }
                try { existing.updateDataValue("displayLabel", childLabelForRow(row)) } catch (Throwable t) { log.debug "existing.updateDataValue(...) failed: ${t.message}" }
                try { existing.updateDataValue("localLabel", newName) } catch (Throwable t) { log.debug "existing.updateDataValue(...) failed: ${t.message}" }
                try { existing.sendEvent(name: "label", value: childLabelForRow(row), displayed: false) } catch (Throwable t) { log.debug "sendEvent(label) failed: ${t.message}" }
            }

            renamed << "${html(oldDisplay)} &rarr; ${html(childLabelForRow(row))}"
        } catch (Throwable t) {
            failed << "${html(row.label ?: uid)}: ${html(safeMessage(t.message))}"
        }
    }

    saveCuratedRows(curated)
    refreshMasterSwitchMembership()

    String result = "<b>Discovered-light rename action</b><br/>"
    if (renamed) result += "<br/><b>Renamed</b><br/>${renamed.join('<br/>')}<br/>"
    if (skipped) result += "<br/><b>Skipped</b><br/>${skipped.join('<br/>')}<br/>"
    if (failed) result += "<br/><b>Failed</b><br/>${failed.join('<br/>')}<br/>"
    atomicState.discoveredRenameResult = (renamed || skipped || failed) ? result : "No discovered-light rename fields were completed."
}

String childLabelForRow(Map row) {
    String custom = (row?.customLabel ?: row?.localLabel ?: "").toString().trim()
    if (custom) return custom
    String base = (row?.label ?: row?.id ?: row?.uid ?: "LIFX Device").toString().trim()
    String prefix = (childNamePrefix ?: "").toString().trim()
    return prefix ? "${prefix} ${base}".toString() : base
}

// row.childLabel is only a cached snapshot written when child devices are created/updated - it
// goes stale (blank) after Clear all Data rebuilds the row fresh, even though the actual
// installed child device is untouched and still has its real name. Read the live device's
// current label when one is installed, rather than trusting that cached field.
String localNameForRow(Map row) {
    def child = getChildDevice(childDniForRow(row))
    if (child) {
        try { return (child.getLabel() ?: child.displayName ?: "").toString() } catch (Throwable ignored) { return "" }
    }
    return (row?.customLabel ?: row?.localLabel ?: "").toString().trim()
}

String cloudUidForRow(Map row) {
    return normalisedUid(row?.id ?: row?.uid ?: row?.cloudUid)
}

String lanUidForRow(Map row) {
    // LAN/source UID from the Hubitat response. This is used for child DNI and matching.
    // Some LIFX devices expose this as Cloud UID + 1.
    return normalisedUid(row?.lanUid ?: row?.lanMac ?: row?.mac ?: row?.sourceMac ?: row?.id ?: row?.uid)
}

String controlUidForRow(Map row) {
    List<String> candidates = controlUidCandidatesForRow(row)
    return candidates ? candidates[0] : ""
}

List<String> controlUidCandidatesForRow(Map row) {
    // LIFX devices in this environment expose two related identifiers:
    // - Cloud UID / serial, usually the protocol target that non-exact devices respond to
    // - LAN/source UID, sometimes Cloud UID + 1, and sometimes the correct target for exact devices
    // To avoid breaking either class, send control packets to a bounded, de-duplicated candidate list.
    List<String> out = []
    Closure add = { val ->
        String uid = normalisedUid(val)
        if (uid && uid != "000000000000" && !out.contains(uid)) out << uid
    }

    // Preferred learned target first.
    add(row?.controlUid)
    add(row?.protocolTargetUid)
    add(row?.target)

    // Then explicit Cloud serial and LAN/source UID fallbacks.
    add(row?.cloudUid)
    add(row?.id)
    add(row?.uid)
    add(row?.lanUid)
    add(row?.lanMac)
    add(row?.mac)
    add(row?.sourceMac)

    return out.take(4)
}

String childDniForRow(Map row) {
    // Once a row has an installed child, row.childDni is the durable identity - it must win over
    // re-deriving from lanUid, which a failed validation cycle can blank (see clearLanFieldsForRow()).
    // Falling back to derivation here would silently point callers like the parseLifx() write-back
    // guard and removableSavedRows() at the wrong (or a nonexistent) DNI, defeating both.
    String persistedDni = row?.childDni?.toString()?.trim()
    if (persistedDni) return persistedDni
    String uid = lanUidForRow(row)
    return uid ? "lifx-curated-${uid}".toString() : ""
}

String removeRowButtonName(String uidValue) {
    String uid = normalisedUid(uidValue)
    return uid ? "removeRow_${uid}".toString() : "removeRow_invalid"
}

// Rows with no installed child device are safe to drop from the saved table without
// affecting anything already created in Hubitat (e.g. a device deleted from LIFX Cloud).
List<Map> removableSavedRows() {
    Map curated = atomicState.curatedRows ?: [:]
    if (!curated) return []
    Map recentRemovals = recentRowRemovals()
    return curated.values()
        .collect { it as Map }
        .findAll { row ->
            String uid = normalisedUid(row.id ?: row.uid)
            !recentRemovals.containsKey(uid) && !getChildDevice(childDniForRow(row))
        }
        .sort { a, b -> compareUid(a.id ?: a.uid, b.id ?: b.uid) }
}

// Rows removed within this window are hidden from removableSavedRows() even if something
// causes a stale re-read of curatedRows right after the click that processed the removal
// (observed in testing: the confirmation message showed correctly, but the button list still
// showed the just-removed row on that same render). This closes the gap regardless of the
// exact platform-level cause. Removals older than the window naturally age out, so a device
// that's legitimately rediscovered later isn't permanently hidden.
Map recentRowRemovals() {
    Map recent = (atomicState.recentRowRemovals ?: [:]) as Map
    Long cutoff = now() - RECENT_REMOVAL_WINDOW_MS
    return recent.findAll { k, ts -> ((ts ?: 0L) as Long) >= cutoff }
}

void removeSavedRowIfNoInstalledChild(String uidValue) {
    String uid = normalisedUid(uidValue)
    if (!uid) return
    Map curated = atomicState.curatedRows ?: [:]
    Map row = curated[uid] as Map
    if (!row) return

    if (getChildDevice(childDniForRow(row))) {
        atomicState.rowRemovalResult = "Cannot remove ${html(childLabelForRow(row))} - an installed child device exists for this row. Remove the device from Hubitat's Devices page first."
        return
    }

    curated.remove(uid)
    saveCuratedRows(curated)
    try { app.removeSetting(childSelectSettingName(uid)) } catch (Throwable t) { log.debug "app.removeSetting(...) failed: ${t.message}" }
    try { app.removeSetting(discoveredLightRenameSettingName(uid)) } catch (Throwable t) { log.debug "app.removeSetting(...) failed: ${t.message}" }
    try { app.removeSetting(removeRowButtonName(uid)) } catch (Throwable t) { log.debug "app.removeSetting(...) failed: ${t.message}" }

    Map recentRemovals = recentRowRemovals()
    recentRemovals[uid] = now()
    atomicState.recentRowRemovals = recentRemovals

    atomicState.rowRemovalResult = "Removed ${html(childLabelForRow(row))} (${uid}) from the saved device table."
}

String driverTypeForRow(Map row) {
    if (!row) return "LIFX Local Unknown"

    String cap = (row.capability ?: "").toString().toLowerCase()
    String mode = (row.driverMode ?: "").toString().toLowerCase()
    String product = (row.productName ?: row.productIdentifier ?: "").toString().toLowerCase()
    Integer lanProduct = safeInt(row.lanProduct ?: row.productId ?: row.product)

    // IR capability is authoritative. Any IR-capable light must use the
    // Plus driver so the infrared management command/attributes are available.
    Boolean ir = truthy(row.hasIr) || cap.contains("infrared") || cap.contains(" ir") || cap.endsWith("ir") || mode.endsWith("ir") || mode.contains("+ ir") || mode.contains("infrared")
    if (ir) return "LIFX Local Plus Colour"

    // Product ID is the strongest local signal after explicit IR capability.
    if (lanProduct in [10,11,18,19,51,61,66,82,85,87,88,100,101]) return "LIFX Local White Mono"
    if (lanProduct in [39,50,60,81,96]) return "LIFX Local Tunable White"
    if (lanProduct in [29,30,45,46,64,65,109,110,111]) return "LIFX Local Plus Colour"
    if (lanProduct in [1,3,20,22,27,28,36,37,40,43,44,49,52,57,59,62,63,68,91,92,93,94,97,98,99,112,130,182]) return "LIFX Local Colour"

    // Product family is the next strongest signal. This prevents CT-only wording being
    // mistaken for RGB colour support.
    Boolean productTunableWhite = product.contains("day and dusk") || product.contains("white to warm") || product.contains("warm to white")
    Boolean productWhiteMono = product.contains("mini white") || product.contains("filament") || product.contains("white mono") || product.contains("white 800") || product.contains("white 900")
    if (productWhiteMono) return "LIFX Local White Mono"
    if (productTunableWhite) return "LIFX Local Tunable White"

    Boolean hasRealColour = truthy(row.hasColor) ||
        cap.contains("colour light") || cap.contains("color light") ||
        cap.contains("multizone colour") || cap.contains("multizone color") ||
        cap.contains("matrix/tile colour") || cap.contains("matrix/tile color") ||
        mode.contains("colour + ct") || mode.contains("color + ct") ||
        mode.contains("colour + colour temperature") || mode.contains("color + color temperature") ||
        mode.contains("+ colour +") || mode.contains("+ color +")

    Boolean ctOnly = truthy(row.hasVariableColorTemp) ||
        cap.contains("tunable white") || cap.contains("variable ct") ||
        cap.contains("colour temperature") || cap.contains("color temperature") ||
        mode.contains("colour temperature") || mode.contains("color temperature") ||
        mode.contains("+ ct")

    if (hasRealColour && ir) return "LIFX Local Plus Colour"
    if (hasRealColour) return "LIFX Local Colour"
    if (ctOnly) return "LIFX Local Tunable White"
    return "LIFX Local White Mono"
}


Boolean driverNamesEquivalent(String installedName, String expectedName) {
    String a = normaliseDriverDisplayName(installedName)
    String b = normaliseDriverDisplayName(expectedName)
    return a && b && a == b
}

String normaliseDriverDisplayName(String value) {
    return (value ?: "").toString().replace("LIFX Local", "LIFX Local").trim()
}

String installedDriverName(child) {
    if (!child) return ""
    // Each fallback must only be tried when the previous one came back genuinely blank, not
    // merely absent - `?: ""` on a null typeName previously returned "" via the Elvis operator
    // without throwing, so the return fired immediately and the other two fallbacks were dead code.
    String name = ""
    try { name = child.typeName?.toString() ?: "" } catch (Throwable t) { log.debug "child.typeName lookup failed: ${t.message}" }
    if (name) return name
    try { name = child.getTypeName()?.toString() ?: "" } catch (Throwable t) { log.debug "child.getTypeName(...) failed: ${t.message}" }
    if (name) return name
    try { name = child.getDataValue('driverType')?.toString() ?: "" } catch (Throwable t) { log.debug "child.getDataValue(...) failed: ${t.message}" }
    return name
}

Boolean rowReadyForChild(Map row) {
    return row && (row.ip ?: '').toString().trim() && (row.label ?: '').toString().trim() && lanUidForRow(row) && controlUidForRow(row)
}

void createOrUpdateSelectedChildDevicesFromCurated() {
    List selected = selectedChildUidsFromCheckboxes()
    createOrUpdateChildDevicesForUids(selected, "selected child devices", isMasterSwitchSelected())
}

void createOrUpdateAllChildDevicesFromCurated() {
    List uids = childCreationOptions().keySet().collect { it.toString() }
    createOrUpdateChildDevicesForUids(uids, "all listed child devices", true)
}

void createOrUpdateChildDevicesForUids(List selectedUids, String actionLabel = "selected child devices", Boolean ensureMasterSwitch = false) {
    Map curated = atomicState.curatedRows ?: [:]
    if (!curated) {
        atomicState.childCreateResult = "No curated rows available. Run Discovery first."
        return
    }

    List selected = (selectedUids ?: []).collect { normalisedUid(it) }.findAll { it }.unique()
    if (!selected && !ensureMasterSwitch) {
        atomicState.childCreateResult = "No child devices selected."
        return
    }

    List created = []
    List updated = []
    List skipped = []
    List failed = []
    // Tracks which checkbox settings to clear once their row is successfully created/updated -
    // ticking a box means "select this for creation"; once that job is done the box should revert
    // to unticked, not stay permanently selected. Skipped/failed rows are left ticked so a retry
    // after fixing the underlying issue is one click away. Must match the exact uid precedence
    // childCreationOptions() used to build the checkbox's setting name in the first place
    // (row.id/row.uid before row.lanUid) - a different precedence would clear the wrong setting.
    List<String> processedSelectionUids = []

    curated.values()
        .collect { it as Map }
        .findAll { row -> selected.contains(normalisedUid((row as Map).id ?: (row as Map).uid ?: (row as Map).lanUid)) }
        .sort { a, b ->
            String al = ((a as Map).label ?: "").toString().toLowerCase()
            String bl = ((b as Map).label ?: "").toString().toLowerCase()
            Integer cmp = al <=> bl
            if (cmp != 0) return cmp
            return compareUid((a as Map).id ?: (a as Map).uid ?: (a as Map).lanUid, (b as Map).id ?: (b as Map).uid ?: (b as Map).lanUid)
        }
        .each { item ->
        Map row = item as Map
        String selectionUid = normalisedUid(row.id ?: row.uid ?: row.lanUid)
        // Pick up any rename typed into the field but never explicitly applied via "Apply local
        // names" - otherwise create/update silently falls back to the detected name if that
        // separate step was skipped or came after this click instead of before it.
        String pendingRename = discoveredLightRenameSettingValue(selectionUid)
        if (pendingRename && pendingRename.size() <= 80) applyRenameToRow(row, selectionUid, pendingRename)
        String cloudUid = cloudUidForRow(row)
        String lanUid = lanUidForRow(row)
        String uid = lanUid ?: cloudUid
        String label = childLabelForRow(row)
        String dni = childDniForRow(row)
        String driverType = driverTypeForRow(row)

        if (!rowReadyForChild(row)) {
            skipped << "${html(row.label ?: uid ?: 'unknown')}: missing Label, UID or IP address"
            return
        }

        try {
            def existing = getChildDevice(dni)
            if (existing) {
                String currentDriver = installedDriverName(existing)
                if (currentDriver && !driverNamesEquivalent(currentDriver, driverType)) {
                    // Do not push expected-driver data (updateChildDataValues) or bookkeeping onto a
                    // child that's actually running a different driver - row.childDriver records what
                    // is really installed, not what this row wanted, since rowIsColourCapable() and
                    // rowSupportsColorTemperature() trust it to decide which commands are safe to send.
                    row.childDni = dni
                    row.childDriver = currentDriver
                    row.childStatus = "Driver mismatch: installed ${currentDriver}; expected ${driverType}"
                    skipped << "${html(label)}: installed driver is '${html(currentDriver)}', expected '${html(driverType)}'. Hubitat cannot safely change this child driver from the parent app; delete/recreate the child or change its driver manually."
                    return
                }
                try { existing.setLabel(label) } catch (Throwable t) { log.debug "existing.setLabel(...) failed: ${t.message}" }
                updateChildDataValues(existing, row, driverType)
                row.childDni = dni
                row.childDriver = driverType
                row.childLabel = label
                row.childStatus = "Updated"
                updated << "${html(label)} (${html(driverType)})"
                if (selectionUid) processedSelectionUids << selectionUid
            } else {
                def child = addChildDevice(
                    "Hubitat Integrations",
                    driverType,
                    dni,
                    [
                        label: label,
                        name: driverType,
                        isComponent: false,
                        data: childDataMap(row, driverType)
                    ]
                )
                row.childDni = dni
                row.childDriver = driverType
                row.childLabel = label
                row.childStatus = "Created"
                created << "${html(label)} (${html(driverType)})"
                if (selectionUid) processedSelectionUids << selectionUid
                syncChildRuntimeAttributes(child, row, driverType)
                try { child.refresh() } catch (Throwable t) { log.debug "child.refresh(...) failed: ${t.message}" }
            }
            curated[row.id ?: row.uid ?: uid] = row
        } catch (com.hubitat.app.exception.UnknownDeviceTypeException e) {
            row.childStatus = "Driver missing: ${driverType}"
            failed << "${html(label)}: driver '${html(driverType)}' is not installed"
        } catch (Throwable t) {
            row.childStatus = "Failed: ${safeMessage(t.message)}"
            failed << "${html(label)}: ${html(safeMessage(t.message))}"
        }
        // Blocks the button-handler request that the user's click is waiting on; total blocking
        // time scales linearly with the number of devices selected for create/update at once.
        pauseExecution(100)
    }

    saveCuratedRows(curated)

    processedSelectionUids.unique().each { uid ->
        try { app.removeSetting(childSelectSettingName(uid)) } catch (Throwable t) { log.debug "app.removeSetting(...) failed: ${t.message}" }
    }

    List<String> sections = []
    if (created) sections << "<b>Created (${created.size()})</b><br/>${created.join('<br/>')}"
    if (updated) sections << "<b>Updated (${updated.size()})</b><br/>${updated.join('<br/>')}"
    if (skipped) sections << "<b>Skipped (${skipped.size()})</b><br/>${skipped.join('<br/>')}"
    if (failed) sections << "<b>Failed (${failed.size()})</b><br/>${failed.join('<br/>')}"
    if (ensureMasterSwitch) {
        createOrUpdateFastGroupChildDevice()
        // Report the Master Switch result unconditionally, not just on failure - a successful
        // create/update was previously silently dropped whenever no other lights were selected
        // in the same action, leaving the UI claiming "No changes were required" despite the
        // Master Switch actually having been created or updated.
        String masterResult = (atomicState.childCreateResult ?: "").toString()
        refreshMasterSwitchMembership()
        if (masterResult) sections << "<b>LIFX MASTER SWITCH</b><br/>${masterResult}"
    } else {
        refreshMasterSwitchMembership()
    }
    String childResult = sections ? sections.join('<br/><br/>') : "No changes were required."
    if (created) {
        // Only a genuinely new child gets the default-polling treatment - an ordinary update
        // (e.g. IP resync) must not reset an already-configured polling preference.
        enableDefaultStatusPollingAfterChildCreation()
    } else if (updated) {
        try { configureStatusPolling(false) } catch (Throwable t) { log.debug "configureStatusPolling(...) failed: ${t.message}" }
    }

    atomicState.childCreateResult = childResult
}

void enableDefaultStatusPollingAfterChildCreation() {
    // Safe default after child creation: LAN-only LIGHT.GET_POWER polling every 2 minutes.
    // This does not call the LIFX Cloud API, firmware discovery, product/version lookup,
    // brightness polling, colour polling or full child refresh. Only defaults settings that are
    // still unset, so an existing installation's polling choice survives adding one more child.
    try { if (settings["lifxStatusPollingEnabled"] == null) app.updateSetting("lifxStatusPollingEnabled", [type: "bool", value: true]) } catch (Throwable t) { log.debug "app.updateSetting(...) failed: ${t.message}" }
    try { if (settings["lifxStatusPollIntervalMinutes"] == null) app.updateSetting("lifxStatusPollIntervalMinutes", [type: "enum", value: "2"]) } catch (Throwable t) { log.debug "app.updateSetting(...) failed: ${t.message}" }
    try {
        configureStatusPolling(false)
        atomicState.statusPollingResult = "Timed child status polling enabled by child-device creation: on/off status only, every 2 minutes."
    } catch (Throwable t) {
        atomicState.statusPollingResult = "Timed child status polling could not be enabled after child-device creation: ${html(safeMessage(t.message))}"
        log.warn atomicState.statusPollingResult
    }
}

Map childDataMap(Map row, String driverType) {
    String cloudUid = cloudUidForRow(row)
    String lanUid = lanUidForRow(row)
    String controlUid = controlUidForRow(row)
    [
        // uid/lanUid are the LAN source UID used for stable Hubitat child identity.
        // controlUid is the LIFX protocol target used inside command packets.
        uid: "${lanUid ?: ''}",
        lanUid: "${lanUid ?: ''}",
        controlUid: "${controlUid ?: ''}",
        protocolTargetUid: "${controlUid ?: ''}",
        controlUidCandidates: "${controlUidCandidatesForRow(row).join(',')}",
        cloudUid: "${cloudUid ?: ''}",
        ip: "${row.ip ?: ''}",
        port: "${row.port ?: LIFX_PORT}",
        label: "${row.label ?: ''}",
        displayLabel: "${childLabelForRow(row)}",
        localLabel: "${row.customLabel ?: row.localLabel ?: ''}",
        group: "${row.groupName ?: ''}",
        productName: "${row.productName ?: ''}",
        productIdentifier: "${row.productIdentifier ?: ''}",
        capability: "${row.capability ?: cloudCapability(row)}",
        driverMode: "${row.driverMode ?: cloudDriverMode(row)}",
        driverType: "${driverType}",
        hasColor: "${truthy(row.hasColor)}",
        hasVariableColorTemp: "${truthy(row.hasVariableColorTemp)}",
        hasIr: "${truthy(row.hasIr)}",
        minKelvin: "${row.minKelvin ?: ''}",
        maxKelvin: "${row.maxKelvin ?: ''}"
    ]
}

void updateChildDataValues(child, Map row, String driverType) {
    childDataMap(row, driverType).each { k, v ->
        try { child.updateDataValue(k.toString(), v == null ? "" : v.toString()) } catch (Throwable t) { log.debug "child.updateDataValue(...) failed: ${t.message}" }
    }
    syncChildRuntimeAttributes(child, row, driverType)
}

void syncChildRuntimeAttributes(child, Map row, String driverType = "") {
    if (!child || !row) return

    // Data values drive command routing, but Hubitat's Commands page shows current-state
    // attributes. When an IP address changes, update both immediately so users do not
    // need to manually Initialize the child device to clear the old Lan Ip display.
    try { child.sendEvent(name: "uid", value: "${lanUidForRow(row) ?: cloudUidForRow(row) ?: ''}", displayed: false) } catch (Throwable t) { log.debug "sendEvent(uid) failed: ${t.message}" }
    try { child.sendEvent(name: "lanIp", value: "${row.ip ?: ''}", displayed: false) } catch (Throwable t) { log.debug "sendEvent(lanIp) failed: ${t.message}" }
    try { child.sendEvent(name: "label", value: "${childLabelForRow(row)}", displayed: false) } catch (Throwable t) { log.debug "sendEvent(label) failed: ${t.message}" }

    if (truthy(row.hasVariableColorTemp)) {
        Integer kelvin = safeInt(row.kelvin) ?: safeInt(row.colorTemperature) ?: null
        if (kelvin) {
            try { child.sendEvent(name: "colorTemperature", value: kelvin, displayed: false) } catch (Throwable t) { log.debug "sendEvent(colorTemperature) failed: ${t.message}" }
        }
    }
    if (driverType) {
        try { child.updateDataValue("driverType", driverType.toString()) } catch (Throwable t) { log.debug "child.updateDataValue(...) failed: ${t.message}" }
    }
}


// ---------------- Fast aggregate / bulk control ----------------

String fastGroupDni() {
    return MASTER_SWITCH_DNI
}

String fastGroupLabel() {
    String prefix = (childNamePrefix ?: "").toString().trim()
    return prefix ? "${prefix} LIFX MASTER SWITCH".toString() : "LIFX MASTER SWITCH"
}

void createOrUpdateFastGroupChildDevice() {
    String dni = fastGroupDni()
    String label = fastGroupLabel()
    String driverType = "LIFX Master Switch"
    try {
        def existing = getChildDevice(dni)
        if (existing) {
            try { existing.setLabel(label) } catch (Throwable t) { log.debug "existing.setLabel(...) failed: ${t.message}" }
            try { existing.updateDataValue("driverType", driverType) } catch (Throwable t) { log.debug "existing.updateDataValue(...) failed: ${t.message}" }
            try { existing.updateDataValue("groupMode", "fast-bulk") } catch (Throwable t) { log.debug "existing.updateDataValue(...) failed: ${t.message}" }
            try { existing.updateDataValue("managedBy", "LIFX Light Manager") } catch (Throwable t) { log.debug "existing.updateDataValue(...) failed: ${t.message}" }
            refreshMasterSwitchMembership(existing)
            atomicState.childCreateResult = "Updated LIFX MASTER SWITCH device: ${html(label)}"
            return
        }
        addChildDevice(
            "Hubitat Integrations",
            driverType,
            dni,
            [
                label: label,
                name: driverType,
                isComponent: false,
                data: [driverType: driverType, groupMode: "fast-bulk", managedBy: "LIFX Light Manager"]
            ]
        )
        refreshMasterSwitchMembership()
        atomicState.childCreateResult = "Created LIFX MASTER SWITCH device: ${html(label)}"
    } catch (com.hubitat.app.exception.UnknownDeviceTypeException e) {
        atomicState.childCreateResult = "LIFX Master Switch driver is not installed: ${html(driverType)}"
    } catch (Throwable t) {
        atomicState.childCreateResult = "Failed to create LIFX MASTER SWITCH: ${html(safeMessage(t.message))}"
    }
}

List<String> managedLifxDriverNames() {
    return [
        "LIFX Local White Mono",
        "LIFX Local Tunable White",
        "LIFX Local Colour",
        "LIFX Local Plus Colour"
    ]
}

String childDataValue(child, String key) {
    if (!child || !key) return ""
    try { return child.getDataValue(key)?.toString() ?: "" } catch (Throwable t) { log.debug "child.getDataValue(...) failed: ${t.message}" }
    return ""
}

Boolean isManagedLifxLightChild(child) {
    if (!child) return false
    String dni = ""
    String type = ""
    try { dni = child.deviceNetworkId?.toString() ?: "" } catch (Throwable t) { log.debug "dni assignment failed: ${t.message}" }
    if (dni == fastGroupDni()) return false
    try { type = child.typeName?.toString() ?: "" } catch (Throwable t) { log.debug "type assignment failed: ${t.message}" }
    if (!type) type = childDataValue(child, "driverType")
    return managedLifxDriverNames().contains(type)
}

List managedLifxLightChildren() {
    return getChildDevices()
        .findAll { child -> isManagedLifxLightChild(child) }
        .sort { a, b ->
            String al = ""
            String bl = ""
            try { al = a.displayName?.toString()?.toLowerCase() ?: "" } catch (Throwable t) { log.debug "al assignment failed: ${t.message}" }
            try { bl = b.displayName?.toString()?.toLowerCase() ?: "" } catch (Throwable t) { log.debug "bl assignment failed: ${t.message}" }
            return al <=> bl
        }
}

Map rowForManagedChild(child) {
    if (!child) return [:]

    // A copy: the row below is filled in from the child's own data, and must not alter this
    // execution's cached saved table (see curatedRowsOnce()).
    Map row = [:] + ((rowForChild(child) ?: [:]) as Map)

    // Rebuild from the child device itself so the Master Switch never depends on a stale
    // creation-time cache. This is important when lights are added after the Master Switch
    // was first created, or if the Master Switch is deleted and recreated later.
    String dni = ""
    String type = ""
    String label = ""
    try { dni = child.deviceNetworkId?.toString() ?: "" } catch (Throwable t) { log.debug "dni assignment failed: ${t.message}" }
    try { type = child.typeName?.toString() ?: "" } catch (Throwable t) { log.debug "type assignment failed: ${t.message}" }
    try { label = child.displayName?.toString() ?: "" } catch (Throwable t) { log.debug "label assignment failed: ${t.message}" }

    String uidFromDni = dni.startsWith("lifx-curated-") ? dni.replaceFirst("lifx-curated-", "") : dni
    String lanUid = normalisedUid(childDataValue(child, "lanUid") ?: childDataValue(child, "uid") ?: uidFromDni)
    String controlUid = normalisedUid(childDataValue(child, "controlUid") ?: childDataValue(child, "protocolTargetUid") ?: childDataValue(child, "cloudUid") ?: lanUid)

    row.label = row.label ?: childDataValue(child, "label") ?: label
    row.ip = childDataValue(child, "ip") ?: row.ip
    row.port = childDataValue(child, "port") ?: row.port ?: LIFX_PORT
    row.lanUid = row.lanUid ?: lanUid
    row.uid = row.uid ?: lanUid
    row.id = row.id ?: childDataValue(child, "cloudUid") ?: lanUid
    row.cloudUid = row.cloudUid ?: childDataValue(child, "cloudUid")
    row.controlUid = row.controlUid ?: controlUid
    row.protocolTargetUid = row.protocolTargetUid ?: controlUid
    row.productName = row.productName ?: childDataValue(child, "productName")
    row.productIdentifier = row.productIdentifier ?: childDataValue(child, "productIdentifier")
    row.capability = row.capability ?: childDataValue(child, "capability")
    row.driverMode = row.driverMode ?: childDataValue(child, "driverMode")
    row.hasColor = row.hasColor ?: childDataValue(child, "hasColor")
    row.hasVariableColorTemp = row.hasVariableColorTemp ?: childDataValue(child, "hasVariableColorTemp")
    row.hasIr = row.hasIr ?: childDataValue(child, "hasIr")
    row.minKelvin = row.minKelvin ?: childDataValue(child, "minKelvin")
    row.maxKelvin = row.maxKelvin ?: childDataValue(child, "maxKelvin")
    row.childDni = dni
    row.childDriver = type ?: childDataValue(child, "driverType")

    return row
}

String childDniForBulkRow(Map row) {
    String dni = row?.childDni?.toString() ?: ""
    return dni ?: childDniForRow(row)
}

// The installed child for a row from bulkControlRows(), from the children it already walked;
// falls back to a lookup for a row it did not build.
def bulkChildForRow(Map row) {
    String dni = childDniForBulkRow(row)
    def child = bulkChildrenThisRun != null ? bulkChildrenThisRun[dni] : null
    return child ?: getChildDevice(dni)
}

List<Map> bulkControlRows() {
    // Authoritative source is the current installed child-device list, not atomicState.curatedRows.
    // This ensures LIFX MASTER SWITCH includes all installed lights, including devices added
    // after initial Master Switch creation and after Master Switch recreation.
    //
    // Built once per execution (see bulkRowsThisRun), with each row's sort key worked out once
    // before sorting rather than twice per comparison inside the comparator. Keys are already
    // normalised and never blank here, so plain string order is the same order compareUid() gave.
    //
    // 1.6.13: each row also carries its colour and colour-temperature capability, worked out once
    // here instead of up to three times per light per command, and the child itself is kept (see
    // bulkChildForRow()). The rows are copies (rowForManagedChild()), so these keys are never saved.
    // The children are not sorted by name first any more: the rows are sorted by LAN UID below.
    if (bulkRowsThisRun != null) return bulkRowsThisRun
    List<Map> keyed = []
    Map childrenByDni = [:]
    (getChildDevices() ?: []).each { child ->
        if (!isManagedLifxLightChild(child)) return
        Map row = rowForManagedChild(child) as Map
        if (!row || !(row.ip ?: '').toString().trim()) return
        String key = lanUidForRow(row)
        if (!key) return
        row.colourCapableCached = rowIsColourCapable(row)
        row.ctCapableCached = rowSupportsColorTemperature(row)
        if (row.childDni) childrenByDni[row.childDni.toString()] = child
        keyed << [key: key, row: row]
    }
    keyed.sort { a, b -> (a.key as String) <=> (b.key as String) }
    bulkRowsThisRun = keyed.collect { it.row as Map }
    bulkChildrenThisRun = childrenByDni
    return bulkRowsThisRun
}


Integer statusPollIntervalMinutes() {
    Integer minutes = safeInt(lifxStatusPollIntervalMinutes) ?: 2
    return clampInt(minutes, 1, 30)
}

Boolean statusPollingEnabled() {
    try { return lifxStatusPollingEnabled == true || lifxStatusPollingEnabled?.toString() == "true" } catch (Throwable t) { log.debug "lifxStatusPollingEnabled lookup failed: ${t.message}" }
    return false
}

void configureStatusPolling(Boolean showResult = true) {
    try { unschedule("pollManagedChildSwitchStatus") } catch (Throwable t) { log.debug "unschedule(...) failed: ${t.message}" }

    if (!statusPollingEnabled()) {
        if (showResult) atomicState.statusPollingResult = "Timed child status polling is disabled."
        return
    }

    Integer minutes = statusPollIntervalMinutes()
    try {
        schedule("0 0/${minutes} * * * ?", "pollManagedChildSwitchStatus")
        atomicState.statusPollingResult = "Timed child status polling enabled: on/off status only, every ${minutes} minute${minutes == 1 ? '' : 's'}."
    } catch (Throwable t) {
        atomicState.statusPollingResult = "Timed child status polling could not be scheduled: ${html(safeMessage(t.message))}"
        log.warn atomicState.statusPollingResult
    }
}

@SuppressWarnings("unused")
def pollManagedChildSwitchStatus() {
    if (settings?.traceLogging) log.debug "TRACE pollManagedChildSwitchStatus ${traceState()}"
    ensureCurrentSchedules()
    if (!statusPollingEnabled()) {
        try { unschedule("pollManagedChildSwitchStatus") } catch (Throwable t) { log.debug "unschedule(...) failed: ${t.message}" }
        return
    }

    List<Map> rows = bulkControlRows()
    if (!rows) {
        atomicState.statusPollingResult = "No installed LIFX child devices available to poll."
        return
    }

    Integer sent = 0
    Integer skipped = 0
    Long started = now()
    rows.each { item ->
        Map row = item as Map
        if ((row.ip ?: '').toString().trim()) {
            sendLifxToRow(row, LIFX_MSG.LIGHT_GET_POWER, [], false, true, "parseChildLifx", 1, 0) // on/off status only
            sent++
            // Blocks this scheduled cron job (schedule("0 0/N * * * ?")) once per managed light on
            // every poll tick; total blocking time scales with fleet size.
            pauseExecution(60)
        } else {
            skipped++
        }
    }

    atomicState.statusPollingResult = "Last on/off status poll sent to ${sent} child device${sent == 1 ? '' : 's'}${skipped ? "; skipped ${skipped} without IP" : ''}. Responses update child switch state as they arrive."
    // Recount only: membership changes go through refreshMasterSwitchMembership() where they happen.
    updateMasterSwitchState()
}

Boolean backgroundMaintenanceEnabled() {
    try { return backgroundMaintenanceOn == true || backgroundMaintenanceOn?.toString() == "true" } catch (Throwable t) { log.debug "backgroundMaintenanceOn lookup failed: ${t.message}" }
    return false
}

void configureBackgroundMaintenance(Boolean showResult = true) {
    BACKGROUND_MAINTENANCE_JOBS.each { jobName ->
        try { unschedule(jobName) } catch (Throwable t) { log.debug "unschedule(${jobName}) failed: ${t.message}" }
    }

    if (!backgroundMaintenanceEnabled()) {
        if (showResult) atomicState.backgroundMaintenanceResult = "Background maintenance is disabled."
        return
    }

    try {
        // Discovery runs once daily to prevent the repeated HubAction queue pressure observed from
        // hourly discovery. Nothing runs between 04:45 and 05:20, when hubs commonly restart (see
        // DISCOVERY_CRON). Do not enable background maintenance on two instances of this app against
        // the same physical fleet.
        schedule(DISCOVERY_CRON, "scheduledBackgroundDiscovery")
        schedule(WIFI_CHECK_CRON, "scheduledBackgroundWifiCheck")
        schedule(FIRMWARE_CHECK_CRON, "scheduledBackgroundFirmwareCheck")
        atomicState.backgroundMaintenanceResult = "Background maintenance enabled: Discovery daily at 03:40, WiFi signal check daily at 03:55, firmware check daily at 04:15."
    } catch (Throwable t) {
        atomicState.backgroundMaintenanceResult = "Background maintenance could not be scheduled: ${html(safeMessage(t.message))}"
        log.warn atomicState.backgroundMaintenanceResult
    }
}

@SuppressWarnings("unused")
void scheduledBackgroundDiscovery() {
    if (settings?.traceLogging) log.debug "TRACE scheduledBackgroundDiscovery ${traceState()}"
    // First run after an upgrade fired at the old 05:00 time, inside the restart window: move the
    // schedule and skip this run; the next one is at 03:40.
    if (ensureCurrentSchedules()) return
    if (!backgroundMaintenanceEnabled()) { try { unschedule("scheduledBackgroundDiscovery") } catch (Throwable t) { log.debug "unschedule(...) failed: ${t.message}" }; return }
    // startCombinedDiscovery() already guards against overlapping a still-in-progress run (manual
    // or otherwise), so this is safe to fire unconditionally on the schedule.
    startCombinedDiscovery()
}

@SuppressWarnings("unused")
void scheduledBackgroundFirmwareCheck() {
    if (settings?.traceLogging) log.debug "TRACE scheduledBackgroundFirmwareCheck ${traceState()}"
    // 04:15 is outside the restart window, so this run goes ahead after re-applying the schedule.
    ensureCurrentSchedules()
    if (!backgroundMaintenanceEnabled()) { try { unschedule("scheduledBackgroundFirmwareCheck") } catch (Throwable t) { log.debug "unschedule(...) failed: ${t.message}" }; return }
    checkDeviceFirmware()
}

@SuppressWarnings("unused")
void scheduledBackgroundWifiCheck() {
    if (settings?.traceLogging) log.debug "TRACE scheduledBackgroundWifiCheck ${traceState()}"
    // First run after an upgrade fired at the old 05:15 time: move the schedule and skip this run.
    if (ensureCurrentSchedules()) return
    if (!backgroundMaintenanceEnabled()) { try { unschedule("scheduledBackgroundWifiCheck") } catch (Throwable t) { log.debug "unschedule(...) failed: ${t.message}" }; return }
    checkWifiSignal()
}

@SuppressWarnings("unused")
void checkDeviceFirmware() {
    // Runs over every saved row with an IP (not just installed children) so not-yet-installed
    // devices get checked too. Manual/on-demand only - firmware isn't available from LIFX Cloud,
    // so this is a separate action from Discovery rather than an extra per-device LAN round-trip
    // added to the already carefully-paced discovery flow.
    atomicState.firmwareCheckStartedAt = now()
    List<Map> rows = (atomicState.curatedRows ?: [:]).values().collect { it as Map }
    Integer sent = 0
    Integer skipped = 0
    rows.each { row ->
        if ((row.ip ?: '').toString().trim()) {
            sendLifx(row.ip.toString(), LIFX_MSG.GET_HOST_FIRMWARE)
            sent++
            pauseExecution(60)
        } else {
            skipped++
        }
    }
    atomicState.firmwareCheckResult = "Firmware check sent to ${sent} device${sent == 1 ? '' : 's'}${skipped ? "; skipped ${skipped} without IP" : ''}. Responses update the Firmware column as they arrive."
    // A single fire-and-forget UDP query per device can drop occasionally, so any row that
    // hasn't responded by this point gets one automatic resend - not a full retry loop.
    if (sent > 0) runInMillis(FIRMWARE_RESEND_DELAY_MS, "resendFirmwareCheck")
}

@SuppressWarnings("unused")
void resendFirmwareCheck() {
    if (settings?.traceLogging) log.debug "TRACE resendFirmwareCheck ${traceState()}"
    Long startedAt = (atomicState.firmwareCheckStartedAt ?: 0L) as Long
    List<Map> rows = (atomicState.curatedRows ?: [:]).values().collect { it as Map }
        .findAll { (it.ip ?: '').toString().trim() && ((it.firmwareCheckedAt ?: 0L) as Long) < startedAt }
    if (!rows) return
    rows.each { row ->
        sendLifx(row.ip.toString(), LIFX_MSG.GET_HOST_FIRMWARE)
        pauseExecution(60)
    }
    atomicState.firmwareCheckResult = "Firmware check resent to ${rows.size()} device${rows.size() == 1 ? '' : 's'} that hadn't responded yet."
}

@SuppressWarnings("unused")
void checkWifiSignal() {
    // Mirrors checkDeviceFirmware() - runs over every saved row with an IP, manual/on-demand
    // only, since WiFi signal isn't available from LIFX Cloud either.
    atomicState.wifiCheckStartedAt = now()
    List<Map> rows = (atomicState.curatedRows ?: [:]).values().collect { it as Map }
    Integer sent = 0
    Integer skipped = 0
    rows.each { row ->
        if ((row.ip ?: '').toString().trim()) {
            sendLifx(row.ip.toString(), LIFX_MSG.GET_WIFI_INFO)
            sent++
            pauseExecution(60)
        } else {
            skipped++
        }
    }
    atomicState.wifiCheckResult = "WiFi signal check sent to ${sent} device${sent == 1 ? '' : 's'}${skipped ? "; skipped ${skipped} without IP" : ''}. Responses update the WiFi Signal column as they arrive."
    if (sent > 0) runInMillis(WIFI_CHECK_RESEND_DELAY_MS, "resendWifiCheck")
}

@SuppressWarnings("unused")
void resendWifiCheck() {
    if (settings?.traceLogging) log.debug "TRACE resendWifiCheck ${traceState()}"
    Long startedAt = (atomicState.wifiCheckStartedAt ?: 0L) as Long
    List<Map> rows = (atomicState.curatedRows ?: [:]).values().collect { it as Map }
        .findAll { (it.ip ?: '').toString().trim() && ((it.wifiCheckedAt ?: 0L) as Long) < startedAt }
    if (!rows) return
    rows.each { row ->
        sendLifx(row.ip.toString(), LIFX_MSG.GET_WIFI_INFO)
        pauseExecution(60)
    }
    atomicState.wifiCheckResult = "WiFi signal check resent to ${rows.size()} device${rows.size() == 1 ? '' : 's'} that hadn't responded yet."
}

// Membership changes (a light added, updated or deleted, discovery finishing) and the Master
// Switch's own refresh land here: the member list is rebuilt from the installed children, then the
// aggregate is recounted.
void refreshMasterSwitchMembership(masterDevice = null) {
    if (settings?.traceLogging) log.debug "TRACE refreshMasterSwitchMembership ${traceState()}"
    updateMasterSwitchState(masterDevice, true)
}

// The Master Switch's members: the DNIs of the installed LIFX lights it controls, kept in state.
// Worked out here, and only here, by walking every child and checking it is a managed light with
// an IP. This runs only when membership can change: refreshMasterSwitchMembership() (lights
// created or updated, discovery finishing), the Master Switch's own refresh, a member that
// has disappeared, or after saveCuratedRows()/updated() drop the list (see invalidateMasterMembers()).
List<String> rebuildMasterMembers(List children) {
    List<String> members = []
    (children ?: []).each { child ->
        if (!isManagedLifxLightChild(child) || !masterMemberIsControllable(child)) return
        String dni = child.deviceNetworkId?.toString()
        if (dni) members << dni
    }
    members.sort()
    state.masterMembers = members
    return members
}

// Drops the cached member list so the next Master Switch update rebuilds it. A state key removal,
// written with the rest of state at the end of the execution; nothing is walked here.
void invalidateMasterMembers() {
    if (state.masterMembers != null) state.remove("masterMembers")
}

// The one place the Master Switch's aggregate is worked out: switch (on when any member is on),
// memberCount and onMemberCount.
//
// Cost per run (1.6.13): one getChildDevices() call, one deviceNetworkId per child and one cached
// switch value per member, against the member list kept in state. It does not touch the saved
// device table, rows, UIDs or driver types: before 1.6.13 every run re-derived membership for every
// light (about 130 app method calls per light command on an eleven-light fleet). A full recount of
// the members' own switch values is used rather than adjusting onMemberCount from the change a
// driver passes in, so the count can never drift from what the lights show. Each attribute is sent
// only when its value actually changed.
void updateMasterSwitchState(masterDevice = null, Boolean rebuildMembers = false) {
    if (settings?.traceLogging) log.debug "TRACE updateMasterSwitchState rebuild=${rebuildMembers} ${traceState()}"
    List children = getChildDevices() ?: []
    Map byDni = [:]
    children.each { c -> String d = c?.deviceNetworkId?.toString(); if (d) byDni[d] = c }
    def dev = masterDevice ?: byDni[MASTER_SWITCH_DNI]
    if (!dev) return
    List<String> members = (rebuildMembers || state.masterMembers == null) ? rebuildMasterMembers(children) : (state.masterMembers as List<String>)
    // A member deleted from the Devices page: rebuild once rather than count a light that is gone.
    if (members.any { !byDni.containsKey(it) }) members = rebuildMasterMembers(children)
    Integer total = members.size()
    Integer onCount = 0
    members.each { dni ->
        try { if (byDni[dni].currentValue('switch') == 'on') onCount++ } catch (Throwable t) { log.debug "child.currentValue(switch) failed: ${t.message}" }
    }
    // Level is not touched here - the Master Switch is a virtual aggregate with no physical
    // brightness of its own to refresh from the network, so a refresh should preserve whatever
    // level was last actually commanded rather than inventing a binary 100/0 from on/off count.
    // Membership can change independently of any single command (a child deleted, or added after
    // this Master Switch already existed), so switch is recomputed here too - deleting the last
    // active child must not leave the Master Switch showing "on" with memberCount 0.
    sendMasterEventIfChanged(dev, "switch", onCount > 0 ? "on" : "off")
    sendMasterEventIfChanged(dev, "memberCount", total)
    sendMasterEventIfChanged(dev, "onMemberCount", onCount)
    try {
        if ((dev.getDataValue("memberCount") ?: "") != total.toString()) dev.updateDataValue("memberCount", total.toString())
    } catch (Throwable t) { log.debug "dev.updateDataValue(memberCount) failed: ${t.message}" }
}

// Same membership rule bulkControlRows() applies (a light needs an IP and a LAN UID to be
// commanded), without building the row: the IP is normally on the child's own data, and only a
// light without one falls back to its saved row. Used only when the member list is rebuilt.
private Boolean masterMemberIsControllable(child) {
    if (childDataValue(child, "ip").trim()) return true
    Map row = rowForManagedChild(child)
    return (row?.ip ?: '').toString().trim() && lanUidForRow(row) ? true : false
}

private void sendMasterEventIfChanged(dev, String name, value) {
    try {
        if (dev.currentValue(name)?.toString() == value?.toString()) return
        dev.sendEvent(name: name, value: value)
    } catch (Throwable t) { log.debug "Master Switch sendEvent(${name}) failed: ${t.message}" }
}

// Individual child commands and parsed LAN responses update that one light's own switch state;
// this brings the Master Switch's aggregate along with it. A burst of light commands (a rule or
// a Google Home routine switching several lights) is coalesced into one updateMasterSwitchState()
// run: each request replaces the pending one (overwrite: true), so the update runs once, 500 ms
// after the last light in the burst.
//
// Before 1.6.12 this stamped a token in state and called unschedule() before scheduling - a state
// write and an extra scheduler call on every light command - because the reconciliation it
// scheduled was a full fleet rebuild that had to be kept from running twice. The update is now a
// read of one cached value per light that sends nothing unless something changed, so a duplicate
// run that slips through costs almost nothing and needs no guard.
//
// 1.6.13 drivers call this only when a light's switch value actually changed, and pass that change
// ([dni:, switch:]); it is used for tracing only, since the update recounts the members (see
// updateMasterSwitchState()). The no-argument form stays for older drivers and the app's own calls.
void requestMasterStateReconciliation(Map change = null) {
    if (settings?.traceLogging) log.debug "TRACE requestMasterStateReconciliation dni=${change?.dni} sw=${change?.switch} ${traceState()}"
    runInMillis(MASTER_RECONCILE_DEBOUNCE_MS, "reconcileMasterSwitchState", [overwrite: true])
}

// Requests the Master Switch update only when this light's switch value actually changes, so a
// level or colour change on a light that was already on schedules nothing.
private void reconcileIfSwitchChanged(String before, String after) {
    if ((before ?: "") != (after ?: "")) requestMasterStateReconciliation()
}

// Scheduled by requestMasterStateReconciliation(). Keeps its Map parameter so a timer scheduled
// by an older version (which passed a token) still runs after an upgrade.
@SuppressWarnings("unused")
def reconcileMasterSwitchState(Map data = null) {
    if (settings?.traceLogging) log.debug "TRACE reconcileMasterSwitchState ${traceState()}"
    updateMasterSwitchState()
}

void groupChildOn(device) {
    if (settings?.traceLogging) log.debug "TRACE groupChildOn dni=${device?.deviceNetworkId} ${traceState()}"
    sendBulkSetPower(LIFX_FULL_ON, 0)
    try { device.sendEvent(name: "switch", value: "on") } catch (Throwable t) { log.debug "sendEvent(switch) failed: ${t.message}" }
    // Brings onMemberCount along with the lights just switched (it previously stayed stale).
    requestMasterStateReconciliation()
}

void groupChildOff(device) {
    if (settings?.traceLogging) log.debug "TRACE groupChildOff dni=${device?.deviceNetworkId} ${traceState()}"
    sendBulkSetPower(LIFX_FULL_OFF, 0)
    try { device.sendEvent(name: "switch", value: "off") } catch (Throwable t) { log.debug "sendEvent(switch) failed: ${t.message}" }
    requestMasterStateReconciliation()
}

void groupChildSetLevel(device, value, duration = 0) {
    if (settings?.traceLogging) log.debug "TRACE groupChildSetLevel dni=${device?.deviceNetworkId} v=${value} ${traceState()}"
    Integer level = clampInt(safeInt(value) ?: 0, PERCENT_MIN, PERCENT_MAX)
    sendBulkSetLevel(level, durationMs(duration))
    try {
        device.sendEvent(name: "level", value: level)
        device.sendEvent(name: "switch", value: level > 0 ? "on" : "off")
    } catch (Throwable t) { log.debug "groupChildSetLevel() sendEvent failed: ${t.message}" }
    requestMasterStateReconciliation()
}

void groupChildSetColor(device, Map colorMap, duration = 0) {
    if (settings?.traceLogging) log.debug "TRACE groupChildSetColor dni=${device?.deviceNetworkId} ${traceState()}"
    Map cmap = colorMap ?: [:]
    Integer hue100 = clampInt(safeInt(cmap.hue) ?: 0, PERCENT_MIN, PERCENT_MAX)
    Integer sat100 = clampInt(intOrDefault(cmap.saturation, 100), PERCENT_MIN, PERCENT_MAX)
    // Level is an independent setting controlled via setLevel() - colour commands preserve the
    // Master Switch's current level rather than accepting their own, since a colour-map input's
    // level field is easy to submit stale/unedited and shouldn't be able to silently change
    // brightness as a side effect of a colour change.
    Integer lvl = clampInt(intOrDefault(device.currentValue('level'), 75), PERCENT_MIN, PERCENT_MAX)
    Integer requestedKelvin = safeInt(cmap.colorTemperature ?: cmap.kelvin) ?: 3500
    Integer dur = durationMs(cmap.duration ?: duration ?: 0)
    sendBulkSetColorOrLevel(hue100, sat100, lvl, requestedKelvin, dur)
    try {
        device.sendEvent(name: "hue", value: hue100)
        device.sendEvent(name: "saturation", value: sat100)
        device.sendEvent(name: "colorTemperature", value: requestedKelvin)
        device.sendEvent(name: "colorMode", value: "RGB")
        device.sendEvent(name: "switch", value: lvl > 0 ? "on" : "off")
    } catch (Throwable t) { log.debug "groupChildSetColor() sendEvent failed: ${t.message}" }
    requestMasterStateReconciliation()
}

void groupChildSetHue(device, value) {
    if (settings?.traceLogging) log.debug "TRACE groupChildSetHue dni=${device?.deviceNetworkId} ${traceState()}"
    groupChildSetColor(device, [hue: value, saturation: intOrDefault(device.currentValue('saturation'), 100)], 0)
}

void groupChildSetSaturation(device, value) {
    if (settings?.traceLogging) log.debug "TRACE groupChildSetSaturation dni=${device?.deviceNetworkId} ${traceState()}"
    groupChildSetColor(device, [hue: device.currentValue('hue') ?: 0, saturation: value], 0)
}

void groupChildSetColorTemperature(device, temperature = 3000, duration = 0) {
    if (settings?.traceLogging) log.debug "TRACE groupChildSetColorTemperature dni=${device?.deviceNetworkId} v=${temperature} ${traceState()}"
    Integer kelvin = clampInt(safeInt(temperature) ?: 3000, 1500, 9000)
    // Same principle as groupChildSetColor(): level is independent, preserved from current state.
    Integer lvl = clampInt(intOrDefault(device.currentValue('level'), 75), PERCENT_MIN, PERCENT_MAX)
    sendBulkSetColorTemperature(kelvin, lvl, durationMs(duration))
    try {
        device.sendEvent(name: "colorTemperature", value: kelvin)
        device.sendEvent(name: "colorMode", value: "CT")
        device.sendEvent(name: "switch", value: lvl > 0 ? "on" : "off")
    } catch (Throwable t) { log.debug "groupChildSetColorTemperature() sendEvent failed: ${t.message}" }
    requestMasterStateReconciliation()
}

void groupChildRefresh(device) {
    if (settings?.traceLogging) log.debug "TRACE groupChildRefresh dni=${device?.deviceNetworkId} ${traceState()}"
    updateMasterSwitchState(device, true)
}

private void runColorEffectGroup(String baseColorName, String targetColorName, Integer periodMs, Integer waveform, Integer baseBrightness, Integer targetBrightness) {
    // Breathe/Pulse are colour effects (hue/saturation, not just brightness) - Mono White and
    // Tunable White bulbs have no physical way to render a hue at all, so they're excluded here
    // the same way the Master Switch's other colour commands (setColor/setColorTemperature)
    // already only send hue/saturation data to bulbs that actually support it.
    List<Map> rows = bulkControlRows().findAll { rowIsColourCapable(it as Map) }
    if (!rows) return
    rows.eachWithIndex { item, idx ->
        Map row = item as Map
        def child = bulkChildForRow(row)
        runColorEffect(row, child, baseColorName, targetColorName, periodMs, waveform, baseBrightness, targetBrightness)
        // Two packets per bulb (colour + waveform) - paced the same as the other bulk-fleet
        // commands to stay within Hubitat's outbound command rate limit.
        if (idx < rows.size() - 1) pauseExecution(60)
    }
}

void groupChildBreathe(device, baseColorName, targetColorName, speedSeconds = null, baseBrightness = null, targetBrightness = null) {
    if (settings?.traceLogging) log.debug "TRACE groupChildBreathe dni=${device?.deviceNetworkId} ${traceState()}"
    runColorEffectGroup(baseColorName as String, targetColorName as String, resolvePeriodMs(speedSeconds as String, BREATHE_PERIOD_MS), WAVEFORM_SINE,
        resolveBrightnessPercent(baseBrightness as String), resolveBrightnessPercent(targetBrightness as String))
}

void groupChildPulse(device, baseColorName, targetColorName, speedSeconds = null, baseBrightness = null, targetBrightness = null) {
    if (settings?.traceLogging) log.debug "TRACE groupChildPulse dni=${device?.deviceNetworkId} ${traceState()}"
    runColorEffectGroup(baseColorName as String, targetColorName as String, resolvePeriodMs(speedSeconds as String, PULSE_PERIOD_MS), WAVEFORM_PULSE,
        resolveBrightnessPercent(baseBrightness as String), resolveBrightnessPercent(targetBrightness as String))
}

// Shared HSBK/power payload builders - both the individual child-device and Master Switch bulk
// command paths build these same LIFX packet payload shapes, so they're factored out here rather
// than duplicated inline at every call site.
List<Integer> buildHsbkPayload(Integer hue, Integer saturation, Integer brightness, Integer kelvin, Integer durationMs = 0) {
    return [0] + u16le(hue ?: 0) + u16le(saturation ?: 0) + u16le(brightness ?: 0) + u16le(kelvin ?: 0) + u32le(durationMs ?: 0)
}

// SetWaveform payload: reserved(1) + transient(1) + HSBK(8) + period(u32) + cycles(f32) +
// skew_ratio(i16, 0=symmetric) + waveform(1). transient=1 means the light settles back to
// whatever it was showing immediately before this packet once the effect naturally finishes -
// combined with sendSetColor(baseColor) sent right before this, that "before" state is the
// chosen base colour, so a very large cycle count plus a later interrupting command is how these
// effects are meant to be stopped, not by exhausting the cycle count.
List<Integer> buildWaveformPayload(Integer hue, Integer saturation, Integer brightness, Integer kelvin, Integer periodMs, Integer waveform) {
    return [0, 1] + u16le(hue ?: 0) + u16le(saturation ?: 0) + u16le(brightness ?: 0) + u16le(kelvin ?: 0) +
        u32le((periodMs ?: 0) as Long) + f32le(WAVEFORM_INDEFINITE_CYCLES) + u16le(0) + [waveform ?: WAVEFORM_SINE]
}

List<Integer> buildSetPowerPayload(Integer power, Integer durationMs = 0) {
    return u16le(power ?: 0) + u32le(durationMs ?: 0)
}

void sendBulkSetPower(Integer power, Integer durationMs = 0) {
    List<Map> rows = bulkControlRows()
    if (!rows) return

    if ((power ?: 0) <= 0) {
        // See childOff()/deviceDefaultLevel(): any fleet member currently running a Breathe/Pulse
        // waveform needs it cancelled with a real SET_COLOR first, or it'll silently resume next
        // time it's powered back on. Only touches rows actually mid-effect - everything else in
        // this bulk-off pass is completely unaffected.
        rows.each { row ->
            def child = bulkChildForRow(row as Map)
            if (child && (child.getDataValue("effectActive") ?: "false") == "true") {
                Integer resetLevel = deviceDefaultLevel(child)
                Integer resetKelvin = deviceDefaultKelvin(child)
                sendFastSetToRow(row as Map, LIFX_MSG.LIGHT_SET_COLOR, buildHsbkPayload(0, 0, scalePercentToLifx(resetLevel), resetKelvin, 0))
                try {
                    child.sendEvent(name: "hue", value: 0)
                    child.sendEvent(name: "saturation", value: 0)
                    child.sendEvent(name: "level", value: resetLevel)
                    child.sendEvent(name: "colorTemperature", value: resetKelvin)
                    child.sendEvent(name: "colorMode", value: "CT")
                    if (rowIsColourCapable(row as Map)) child.sendEvent(name: "colorName", value: deriveColorName(0, 0, resetKelvin))
                } catch (Throwable t) { log.debug "sendBulkSetPower() effect-reset sendEvent failed: ${t.message}" }
                try { child.updateDataValue("effectActive", "false") } catch (Throwable t) { log.debug "sendBulkSetPower() updateDataValue failed: ${t.message}" }
            }
        }
    }

    List<Integer> payload = buildSetPowerPayload(power, durationMs)

    // Fast group power switching uses the original Rob Heyes style fast path: one
    // IP-directed, zero-target/tagged SET_POWER packet per light, no ACK, no response,
    // no callback, no UID-candidate fan-out.
    rows.each { row -> sendFastSetToRow(row as Map, LIFX_MSG.LIGHT_SET_POWER, payload) }

    // A pure power command never invents level state - it only reflects the actual power sent,
    // matching childOff()'s existing behaviour. Overwriting level to 0 here (and not restoring it
    // on the next power-on) made a bulb's cached brightness diverge from reality after an off/on
    // cycle via the Master Switch.
    String sw = (power ?: 0) > 0 ? "on" : "off"
    rows.each { row ->
        def child = bulkChildForRow(row as Map)
        if (child) {
            try { child.sendEvent(name: "switch", value: sw) } catch (Throwable t) { log.debug "sendEvent(switch) failed: ${t.message}" }
        }
    }
}

void sendBulkSetLevel(Integer level, Integer durationMs = 0) {
    List<Map> rows = bulkControlRows()
    if (!rows) return
    Integer brightness = scalePercentToLifx(level)

    // Important for Google Home: a Master dimmer action must be brightness-only.
    // LIFX has no separate "set brightness only" packet, so SET_COLOR must be sent
    // with each bulb's existing H/S/K values preserved. Sending hue=0/sat=0 here
    // makes Google dimming look like a colour/hue change.
    rows.each { item ->
        Map row = item as Map
        def child = bulkChildForRow(row)
        // See childSetLevel()/deviceDefaultLevel(): a real SET_COLOR cancels a running effect, so
        // clear the flag or a later Off would wrongly think one is still active. Also means this
        // row's cached hue/saturation/colorTemperature (frozen at the effect's base colour) can't be
        // trusted below - fall back to the device's own default (same as Off) instead.
        Boolean effectWasActive = effectActiveAndClear(child)
        Integer resetLevel = effectWasActive ? deviceDefaultLevel(child) : null
        Integer resetKelvin = effectWasActive ? deviceDefaultKelvin(child) : null
        if (level <= 0) {
            // LIFX tracks power separately from brightness, so dimming to 0 via SET_COLOR alone
            // leaves the bulb physically powered - a genuine level-0 request needs a real
            // SET_POWER off, matching what an explicit Off command sends.
            if (effectWasActive) {
                sendFastSetToRow(row, LIFX_MSG.LIGHT_SET_COLOR, buildHsbkPayload(0, 0, scalePercentToLifx(resetLevel), resetKelvin, 0))
            }
            sendFastSetToRow(row, LIFX_MSG.LIGHT_SET_POWER, buildSetPowerPayload(LIFX_FULL_OFF, durationMs))
        } else {
            Integer kelvin
            Integer hue = 0
            Integer sat = 0
            if (effectWasActive) {
                kelvin = resetKelvin
            } else {
                kelvin = clampKelvin(row, safeInt(child?.currentValue('colorTemperature')) ?: safeInt(row.defaultKelvin) ?: safeInt(row.minKelvin) ?: 3500)
                // Only replay the cached colour if the light is actually showing it right now (colorMode
                // RGB). If it's in CT/white mode, sending its stale leftover hue/saturation here would drag
                // it back to that old colour as a side effect of a pure brightness change.
                if (rowIsColourCapable(row) && (child?.currentValue('colorMode') ?: '').toString() == 'RGB') {
                    hue = scalePercentToLifx(safeInt(child?.currentValue('hue')) ?: 0)
                    sat = scalePercentToLifx(safeInt(child?.currentValue('saturation')) ?: 0)
                }
            }
            List<Integer> payload = buildHsbkPayload(hue, sat, brightness, kelvin, durationMs)
            sendFastSetToRow(row, LIFX_MSG.LIGHT_SET_COLOR, payload)
            sendPowerOnIfNeeded(row, child, durationMs)
        }
        if (child && effectWasActive) {
            try {
                child.sendEvent(name: "hue", value: 0)
                child.sendEvent(name: "saturation", value: 0)
                child.sendEvent(name: "colorTemperature", value: resetKelvin)
                child.sendEvent(name: "colorMode", value: "CT")
                if (rowIsColourCapable(row)) child.sendEvent(name: "colorName", value: deriveColorName(0, 0, resetKelvin))
            } catch (Throwable t) { log.debug "sendBulkSetLevel() effect-reset sendEvent failed: ${t.message}" }
        }
    }
    rows.each { row ->
        def child = bulkChildForRow(row as Map)
        if (child) {
            try {
                child.sendEvent(name: "level", value: level)
                child.sendEvent(name: "switch", value: level > 0 ? "on" : "off")
            } catch (Throwable t) { log.debug "sendBulkSetLevel() child sendEvent failed: ${t.message}" }
        }
    }
}

private void sendPowerOnIfNeeded(Map row, child, Integer durationMs = 0) {
    // LIFX tracks power state separately from colour/brightness, so a colour/CT/level command alone
    // won't wake a bulb that's physically off - matching Hue-style "set colour implies on" behaviour
    // requires an explicit power-on packet whenever the light isn't already known to be on.
    //
    // Sent every time, whatever Hubitat's cached switch says (GPT-02 reversed, 1.6.11, 2026-11-21;
    // backported from dev). With status polling off, the cached state cannot be known: on 2026-11-21
    // a Master Switch command left bulbs cached "on" while some were physically off, and the
    // next colour-temperature command changed its colour and left it dark while
    // Hubitat reported success. A device whose state cannot be polled gets the instruction carried
    // out, never skipped on a guess. Cost: one unicast packet per level/colour/CT command, which are
    // motion- and user-driven, not the discovery broadcasts behind the earlier overload. Every caller
    // already sends this only for a level above zero.
    try {
        sendFastSetToRow(row, LIFX_MSG.LIGHT_SET_POWER, buildSetPowerPayload(LIFX_FULL_ON, durationMs))
    } catch (Throwable t) { log.debug "sendPowerOnIfNeeded() failed: ${t.message}" }
}

Boolean rowIsColourCapable(Map row) {
    if (!row) return false
    if (row.colourCapableCached != null) return row.colourCapableCached as Boolean
    if (truthy(row.hasColor)) return true
    String driver = (row.childDriver ?: driverTypeForRow(row)).toString().toLowerCase()
    String cap = (row.capability ?: '').toString().toLowerCase()
    String mode = (row.driverMode ?: '').toString().toLowerCase()
    return driver.contains('colour') && !driver.contains('white') ||
        cap.contains('colour light') || cap.contains('color light') ||
        mode.contains('colour +') || mode.contains('color +')
}

// True for anything that can actually show a colour temperature (colour bulbs and Tunable White),
// false only for pure Mono White, which declares no ColorTemperature attribute/capability.
Boolean rowSupportsColorTemperature(Map row) {
    if (!row) return false
    if (row.ctCapableCached != null) return row.ctCapableCached as Boolean
    if (rowIsColourCapable(row)) return true
    String driver = (row.childDriver ?: driverTypeForRow(row)).toString().toLowerCase()
    String cap = (row.capability ?: '').toString().toLowerCase()
    String mode = (row.driverMode ?: '').toString().toLowerCase()
    return driver.contains('tunable') || cap.contains('colour temperature') || cap.contains('color temperature') ||
        mode.contains('colour temperature') || mode.contains('color temperature')
}

void sendBulkSetColorOrLevel(Integer hue100, Integer sat100, Integer level, Integer kelvin, Integer durationMs = 0) {
    List<Map> rows = bulkControlRows()
    if (!rows) return
    rows.each { item ->
        Map row = item as Map
        def child = bulkChildForRow(row)
        // See childSetColor(): a real SET_COLOR (sent below) cancels any running effect on this row.
        effectActiveAndClear(child)
        // Level is independent of colour and must be preserved per-bulb, not forced to a single
        // fleet-wide value - the caller's "level" here comes from the Master Switch's own
        // currentValue('level'), which can be null/stale (e.g. before it's ever been explicitly
        // synced) and previously fell back to a hardcoded 75%, silently changing every bulb's
        // brightness - including ones already at a different level - as a side effect of a pure
        // colour command. Each bulb's own current level is the correct "unchanged" value; the
        // caller's level is only a last-resort fallback for a bulb with no level of its own yet.
        Integer rowLevel = clampInt(intOrDefault(child?.currentValue('level'), level), PERCENT_MIN, PERCENT_MAX)
        Integer brightness = scalePercentToLifx(rowLevel)
        List<Integer> payload
        Integer safeKelvin = null
        if (rowIsColourCapable(row)) {
            safeKelvin = clampKelvin(row, kelvin ?: 3500)
            payload = buildHsbkPayload(scalePercentToLifx(hue100), scalePercentToLifx(sat100), brightness, safeKelvin, durationMs)
        } else {
            // Non-colour-capable lights receive only the requested brightness level. colorTemperature
            // isn't part of Hubitat's standard ColorMap contract, so an ordinary RGB colour command
            // (e.g. "Red") never actually supplies one - using the command's kelvin (which then
            // defaults to 3500) here would silently reset every Tunable White bulb's colour temperature
            // on every Master Switch colour command. Preserve each bulb's own current colour
            // temperature instead, same pattern already used by sendBulkSetLevel().
            Integer preservedKelvin = clampKelvin(row, safeInt(child?.currentValue('colorTemperature')) ?: safeInt(row.defaultKelvin) ?: safeInt(row.minKelvin) ?: kelvin ?: 3500)
            payload = buildHsbkPayload(0, 0, brightness, preservedKelvin, durationMs)
        }
        sendFastSetToRow(row, LIFX_MSG.LIGHT_SET_COLOR, payload)
        if (rowLevel > 0) {
            sendPowerOnIfNeeded(row, child, durationMs)
        } else {
            // LIFX tracks power separately from brightness, so a level-0 colour packet alone
            // leaves the bulb physically powered - send the matching SET_POWER off so the
            // switch:off event published below reflects real bulb state.
            sendFastSetToRow(row, LIFX_MSG.LIGHT_SET_POWER, buildSetPowerPayload(LIFX_FULL_OFF, durationMs))
        }
        if (child) {
            try {
                if (rowIsColourCapable(row)) {
                    child.sendEvent(name: "hue", value: hue100)
                    child.sendEvent(name: "saturation", value: sat100)
                    child.sendEvent(name: "colorMode", value: "RGB")
                    child.sendEvent(name: "colorName", value: deriveColorName(hue100, sat100, safeKelvin))
                }
                child.sendEvent(name: "level", value: rowLevel)
                child.sendEvent(name: "switch", value: rowLevel > 0 ? "on" : "off")
            } catch (Throwable t) { log.debug "sendBulkSetColorOrLevel() child sendEvent failed: ${t.message}" }
        }
    }
}

void sendBulkSetColorTemperature(Integer kelvin, Integer level = 75, Integer durationMs = 0) {
    List<Map> rows = bulkControlRows()
    if (!rows) return
    rows.each { item ->
        Map row = item as Map
        def child = bulkChildForRow(row)
        // See childSetColorTemperature(): a real SET_COLOR (sent below) cancels any running effect.
        effectActiveAndClear(child)
        // Same principle as sendBulkSetColorOrLevel(): preserve each bulb's own current level
        // rather than forcing the whole fleet to the Master Switch's own (possibly null/stale,
        // previously hardcoded-75%-on-fallback) level as a side effect of a colour-temperature-only
        // command. The caller's level is only a last-resort fallback for a bulb with none of its own.
        Integer lvl = clampInt(intOrDefault(child?.currentValue('level'), level), PERCENT_MIN, PERCENT_MAX)
        Integer brightness = scalePercentToLifx(lvl)
        Integer safeKelvin = clampKelvin(row, kelvin ?: 3000)
        List<Integer> payload = buildHsbkPayload(0, 0, brightness, safeKelvin, durationMs)
        sendFastSetToRow(row, LIFX_MSG.LIGHT_SET_COLOR, payload)
        if (lvl > 0) {
            sendPowerOnIfNeeded(row, child, durationMs)
        } else {
            // See sendBulkSetColorOrLevel(): a level-0 colour-temperature packet alone doesn't
            // power the bulb off, so send the matching SET_POWER off explicitly.
            sendFastSetToRow(row, LIFX_MSG.LIGHT_SET_POWER, buildSetPowerPayload(LIFX_FULL_OFF, durationMs))
        }
        if (child) {
            try {
                // Mono White devices declare no ColorTemperature attribute/capability, so only
                // emit CT-related events to rows that actually support it - level/switch apply to
                // every device type regardless.
                if (rowSupportsColorTemperature(row)) {
                    child.sendEvent(name: "colorTemperature", value: safeKelvin)
                    child.sendEvent(name: "hue", value: 0)
                    child.sendEvent(name: "saturation", value: 0)
                    child.sendEvent(name: "colorMode", value: "CT")
                    // colorName is only declared on the colour-capable drivers, not Tunable White -
                    // rowSupportsColorTemperature() above is intentionally broader than that.
                    if (rowIsColourCapable(row)) child.sendEvent(name: "colorName", value: deriveColorName(0, 0, safeKelvin))
                }
                child.sendEvent(name: "level", value: lvl)
                child.sendEvent(name: "switch", value: lvl > 0 ? "on" : "off")
            } catch (Throwable t) { log.debug "sendBulkSetColorTemperature() child sendEvent failed: ${t.message}" }
        }
    }
}

void sendFastSetToRow(Map row, Integer messageType, List<Integer> payload = []) {
    sendFastUdpToIp(row, messageType, payload ?: [])
}

void sendFastUdpToIp(Map row, Integer messageType, List<Integer> payload = []) {
    if (!row?.ip) return
    Integer port = safeInt(row.port) ?: LIFX_PORT
    String packet = buildLifxPacketForTarget(messageType, payload ?: [], "", true, false, false)
    sendHubCommand(new hubitat.device.HubAction(
        packet,
        hubitat.device.Protocol.LAN,
        [
            type: hubitat.device.HubAction.Type.LAN_TYPE_UDPCLIENT,
            destinationAddress: "${row.ip}:${port}",
            encoding: hubitat.device.HubAction.Encoding.HEX_STRING,
            ignoreWarning: true,
            parseWarning: false,
            ignoreResponse: true,
            timeout: 1
        ]
    ))
}

// Every write of the saved device table goes through here, so this execution's cached copy and
// the indexes and control rows built from it are dropped the moment the table changes.
void saveCuratedRows(Map curated) {
    atomicState.curatedRows = curated
    curatedRowsThisRun = null
    curatedIndexThisRun = null
    bulkRowsThisRun = null
    bulkChildrenThisRun = null
    // A light's IP can come or go with the table, which can change Master Switch membership.
    invalidateMasterMembers()
}

// The saved device table, read from atomicState once per execution (see curatedRowsThisRun).
Map curatedRowsOnce() {
    if (curatedRowsThisRun == null) curatedRowsThisRun = (atomicState.curatedRows ?: [:]) as Map
    return curatedRowsThisRun
}

// Lookups rowForChild() needs, built once per execution in one pass over the saved table instead
// of a linear scan of the whole table for every light looked up. First match wins, the same as
// the find() calls these replace.
Map curatedIndexOnce() {
    if (curatedIndexThisRun != null) return curatedIndexThisRun
    Map byDni = [:]
    Map byLan = [:]
    curatedRowsOnce().values().each { item ->
        Map row = item as Map
        String dni = childDniForRow(row)
        if (dni && !byDni.containsKey(dni)) byDni[dni] = row
        String lan = lanUidForRow(row)
        if (lan && !byLan.containsKey(lan)) byLan[lan] = row
    }
    curatedIndexThisRun = [byDni: byDni, byLan: byLan]
    return curatedIndexThisRun
}

Map rowForChild(device) {
    if (!device) return [:]
    String dni = device.deviceNetworkId?.toString()
    Map curated = curatedRowsOnce()
    Map index = curatedIndexOnce()
    Map found = (index.byDni as Map)[dni] as Map
    if (found) return found

    String uid = normalisedUid(device.getDataValue('lanUid') ?: device.getDataValue('uid') ?: dni)
    if (uid && curated[uid]) return curated[uid] as Map

    // Curated rows are normally keyed by Cloud UID, while children are now keyed by LAN UID.
    Map byLan = uid ? (index.byLan as Map)[uid] as Map : null
    if (byLan) return byLan

    String cloudUid = normalisedUid(device.getDataValue('cloudUid'))
    if (cloudUid && curated[cloudUid]) return curated[cloudUid] as Map
    return [:]
}

void childOnOffFallback(device, String value) {
    if (settings?.traceLogging) log.debug "TRACE childOnOffFallback dni=${device?.deviceNetworkId} v=${value} ${traceState()}"
    if ((value ?: "").toString() == "off") childOff(device) else childOn(device)
}

void childOn(device) {
    if (settings?.traceLogging) log.debug "TRACE childOn dni=${device?.deviceNetworkId} ${traceState()}"
    Map row = rowForManagedChild(device)
    String switchBefore = childSwitchValue(device)
    sendSetPower(row, LIFX_FULL_ON, 0)
    try { device.sendEvent(name: "switch", value: "on") } catch (Throwable t) { log.debug "sendEvent(switch) failed: ${t.message}" }
    reconcileIfSwitchChanged(switchBefore, "on")
}

// This light's switch value as Hubitat last recorded it, read before a command changes it so the
// Master Switch is only asked to update when the light actually changes state.
private String childSwitchValue(device) {
    try { return device?.currentValue('switch')?.toString() ?: "" } catch (Throwable t) { log.debug "currentValue(switch) failed: ${t.message}" }
    return ""
}

// Any handler that sends a real SET_COLOR (as opposed to a plain SET_POWER) cancels a running
// Breathe/Pulse waveform on the bulb - not just Off. Clears the effectActive flag so a later Off
// doesn't wrongly think an effect is still running and force an unwanted colour reset. Returns
// whether an effect was actually active, so callers that would otherwise replay stale cached
// hue/saturation/colorTemperature (frozen at the effect's base colour since it started, not the
// bulb's live position) know to fall back to a defined default instead.
private Boolean effectActiveAndClear(device) {
    if (!device) return false
    Boolean wasActive = (device.getDataValue("effectActive") ?: "false") == "true"
    if (wasActive) {
        try { device.updateDataValue("effectActive", "false") } catch (Throwable t) { log.debug "effectActiveAndClear() updateDataValue failed: ${t.message}" }
    }
    return wasActive
}

// The Colour/Plus Colour drivers now expose their own "Default level"/"Default colour temperature"
// preferences (same pattern as the Master Switch's existing defaultCtLevel/defaultColorTemperature),
// used when Off cancels an active Breathe/Pulse effect - each bulb comes back to its own configured
// default instead of one hardcoded value shared by the whole fleet. Falls back to
// EFFECT_RESET_LEVEL/EFFECT_RESET_KELVIN if the device has no preference of its own yet (e.g. an
// older device that predates this feature, or getSetting() being unavailable for any reason).
private Integer deviceDefaultLevel(device) {
    try {
        def v = device?.getSetting("defaultLevel")
        if (v != null) return clampInt(intOrDefault(v, EFFECT_RESET_LEVEL), PERCENT_MIN, PERCENT_MAX)
    } catch (Throwable t) { log.debug "deviceDefaultLevel() getSetting failed: ${t.message}" }
    return EFFECT_RESET_LEVEL
}

private Integer deviceDefaultKelvin(device) {
    try {
        def v = device?.getSetting("defaultColorTemperature")
        if (v != null) return intOrDefault(v, EFFECT_RESET_KELVIN)
    } catch (Throwable t) { log.debug "deviceDefaultKelvin() getSetting failed: ${t.message}" }
    return EFFECT_RESET_KELVIN
}

// Best-effort nearest-match colorName against the same NAMED_COLORS palette already used for the
// Rule Machine breathe/pulse presets, so the label stays meaningfully in sync with the device's
// actual hue/saturation/colorTemperature instead of frozen at whatever it was at device creation
// (colorName is otherwise never republished by any command handler once initialiseGoogleSafeState()
// sets its one-time default). Not exact - the colour picker offers far more colours than 11 named
// presets - just the nearest match, same spirit as any other device's generic colour-name attribute.
private String deriveColorName(Integer hue100, Integer sat100, Integer kelvin) {
    Integer hue = hue100 ?: 0
    Integer sat = sat100 ?: 0
    Integer kel = kelvin ?: 3500
    String bestName = null
    Integer bestDist = null
    // Near-zero saturation reads as white/CT regardless of hue - match by colour temperature
    // against the palette's White-family entries (the ones with saturation 0) instead of hue.
    Boolean matchWhite = sat <= 5
    NAMED_COLORS.each { name, hsk ->
        Boolean isWhiteEntry = (hsk[1] ?: 0) == 0
        if (isWhiteEntry != matchWhite) return
        Integer dist
        if (matchWhite) {
            dist = Math.abs((hsk[2] ?: 3500) - kel)
        } else {
            Integer diff = Math.abs((hsk[0] ?: 0) - hue)
            dist = Math.min(diff, 100 - diff) // hue is a wraparound 0-100 scale
        }
        if (bestDist == null || dist < bestDist) { bestDist = dist; bestName = name }
    }
    return bestName ?: "Soft White"
}

void childOff(device) {
    if (settings?.traceLogging) log.debug "TRACE childOff dni=${device?.deviceNetworkId} ${traceState()}"
    Map row = rowForManagedChild(device)
    String switchBefore = childSwitchValue(device)
    if ((device?.getDataValue("effectActive") ?: "false") == "true") {
        // See deviceDefaultLevel(): cancel the running waveform with a real SET_COLOR before the
        // power-off packet, so it doesn't silently resume next time the light is turned on.
        Integer resetLevel = deviceDefaultLevel(device)
        Integer resetKelvin = deviceDefaultKelvin(device)
        sendFastSetToRow(row, LIFX_MSG.LIGHT_SET_COLOR, buildHsbkPayload(0, 0, scalePercentToLifx(resetLevel), resetKelvin, 0))
        try {
            device.sendEvent(name: "hue", value: 0)
            device.sendEvent(name: "saturation", value: 0)
            device.sendEvent(name: "level", value: resetLevel)
            device.sendEvent(name: "colorTemperature", value: resetKelvin)
            device.sendEvent(name: "colorMode", value: "CT")
            if (rowIsColourCapable(row)) device.sendEvent(name: "colorName", value: deriveColorName(0, 0, resetKelvin))
        } catch (Throwable t) { log.debug "childOff() effect-reset sendEvent failed: ${t.message}" }
        try { device.updateDataValue("effectActive", "false") } catch (Throwable t) { log.debug "childOff() updateDataValue failed: ${t.message}" }
    }
    sendSetPower(row, LIFX_FULL_OFF, 0)
    try { device.sendEvent(name: "switch", value: "off") } catch (Throwable t) { log.debug "sendEvent(switch) failed: ${t.message}" }
    reconcileIfSwitchChanged(switchBefore, "off")
}

void childSetLevel(device, value, duration = 0) {
    if (settings?.traceLogging) log.debug "TRACE childSetLevel dni=${device?.deviceNetworkId} v=${value} ${traceState()}"
    Integer level = clampInt(safeInt(value) ?: 0, PERCENT_MIN, PERCENT_MAX)
    Map row = rowForManagedChild(device)
    String switchBefore = childSwitchValue(device)
    Integer durMs = durationMs(duration)
    Boolean effectWasActive = effectActiveAndClear(device)
    if (level <= 0) {
        // LIFX tracks power separately from brightness, so dimming to 0 via SET_COLOR alone
        // leaves the bulb physically powered - a genuine level-0 request needs a real
        // SET_POWER off, matching what an explicit Off command sends.
        Integer resetKelvin = effectWasActive ? deviceDefaultKelvin(device) : null
        if (effectWasActive) {
            // See deviceDefaultLevel(): cancel the running waveform with a real SET_COLOR before the
            // power-off packet, same as childOff() - dragging the level slider to 0 is otherwise
            // just as capable of silently leaving an effect resumable as an explicit Off is.
            sendSetColor(row, 0, 0, scalePercentToLifx(deviceDefaultLevel(device)), resetKelvin, 0)
        }
        sendSetPower(row, LIFX_FULL_OFF, durMs)
        try {
            device.sendEvent(name: "level", value: 0)
            device.sendEvent(name: "switch", value: "off")
            if (effectWasActive) {
                device.sendEvent(name: "hue", value: 0)
                device.sendEvent(name: "saturation", value: 0)
                device.sendEvent(name: "colorTemperature", value: resetKelvin)
                device.sendEvent(name: "colorMode", value: "CT")
                if (rowIsColourCapable(row)) device.sendEvent(name: "colorName", value: deriveColorName(0, 0, resetKelvin))
            }
        } catch (Throwable t) { log.debug "childSetLevel() sendEvent failed: ${t.message}" }
        reconcileIfSwitchChanged(switchBefore, "off")
        return
    }
    Integer kelvin
    Integer hue
    Integer sat
    if (effectWasActive) {
        // Cached hue/saturation/colorTemperature are frozen at whatever the effect's base colour
        // was when it started (see runColorEffect()), not the bulb's live in-animation position -
        // replaying them here would freeze the light on that stale colour as a side effect of a
        // plain brightness change. Fall back to the device's own default (same as Off) instead.
        kelvin = deviceDefaultKelvin(device)
        hue = 0
        sat = 0
    } else {
        kelvin = clampKelvin(row, safeInt(device.currentValue('colorTemperature')) ?: safeInt(row.minKelvin) ?: 3500)
        // Only replay the cached colour if the light is actually showing it right now (colorMode
        // RGB) - otherwise a stale leftover hue/saturation would drag a CT/white light back to an
        // old colour as a side effect of a pure brightness change.
        Boolean isRgb = (device.currentValue('colorMode') ?: '').toString() == 'RGB'
        hue = isRgb ? scalePercentToLifx(device.currentValue('hue') ?: 0) : 0
        sat = isRgb ? scalePercentToLifx(device.currentValue('saturation') ?: 0) : 0
    }
    Integer bri = scalePercentToLifx(level)
    sendSetColor(row, hue, sat, bri, kelvin, durMs)
    // LIFX tracks power separately from brightness, so setLevel() alone won't wake a bulb that's
    // physically off - send an explicit power-on to match standard SwitchLevel/Hue-style behaviour.
    sendPowerOnIfNeeded(row, device, durMs)
    try {
        device.sendEvent(name: "level", value: level)
        device.sendEvent(name: "switch", value: "on")
        if (effectWasActive) {
            device.sendEvent(name: "hue", value: 0)
            device.sendEvent(name: "saturation", value: 0)
            device.sendEvent(name: "colorTemperature", value: kelvin)
            device.sendEvent(name: "colorMode", value: "CT")
            if (rowIsColourCapable(row)) device.sendEvent(name: "colorName", value: deriveColorName(0, 0, kelvin))
        }
    } catch (Throwable t) { log.debug "childSetLevel() sendEvent failed: ${t.message}" }
    reconcileIfSwitchChanged(switchBefore, "on")
    // No blocking inline refresh after SET commands - events are updated optimistically.
}

void childSetColorTemperature(device, temp, level = null, duration = 0) {
    if (settings?.traceLogging) log.debug "TRACE childSetColorTemperature dni=${device?.deviceNetworkId} v=${temp} ${traceState()}"
    Map row = rowForManagedChild(device)
    String switchBefore = childSwitchValue(device)
    // A real SET_COLOR (sent below regardless of branch) cancels any running Breathe/Pulse waveform,
    // so clear the flag or a later Off would wrongly think an effect is still active and force an
    // unwanted colour reset - this command already sets its own explicit kelvin/hue/saturation, so
    // unlike childSetLevel() there's no stale-colour-replay concern to also guard against.
    effectActiveAndClear(device)
    Integer kelvin = clampKelvin(row, safeInt(temp) ?: 3500)
    Integer lvl = clampInt(firstNonNullInt([level, device.currentValue('level')], 100), PERCENT_MIN, PERCENT_MAX)
    Integer durMs = durationMs(duration)
    sendSetColor(row, 0, 0, scalePercentToLifx(lvl), kelvin, durMs)
    // Colour-temperature commands should wake the bulb, matching Hue-style rule behaviour. A
    // level-0 request is the flip side of that contract - LIFX tracks power separately from
    // brightness, so the colour packet alone won't turn the bulb off.
    if (lvl > 0) {
        sendPowerOnIfNeeded(row, device, durMs)
    } else {
        sendSetPower(row, LIFX_FULL_OFF, durMs)
    }
    try {
        device.sendEvent(name: "colorTemperature", value: kelvin)
        device.sendEvent(name: "level", value: lvl)
        device.sendEvent(name: "hue", value: 0)
        device.sendEvent(name: "saturation", value: 0)
        device.sendEvent(name: "colorMode", value: "CT")
        if (rowIsColourCapable(row)) device.sendEvent(name: "colorName", value: deriveColorName(0, 0, kelvin))
        device.sendEvent(name: "switch", value: lvl > 0 ? "on" : "off")
    } catch (Throwable t) { log.debug "childSetColorTemperature() sendEvent failed: ${t.message}" }
    reconcileIfSwitchChanged(switchBefore, lvl > 0 ? "on" : "off")
    // No blocking inline refresh after SET commands - events are updated optimistically.
}

void childSetColor(device, Map colorMap, duration = 0) {
    if (settings?.traceLogging) log.debug "TRACE childSetColor dni=${device?.deviceNetworkId} ${traceState()}"
    Map row = rowForManagedChild(device)
    String switchBefore = childSwitchValue(device)
    // See childSetColorTemperature(): a real SET_COLOR (sent below) cancels any running effect, so
    // clear the flag here too.
    effectActiveAndClear(device)
    Integer hue100 = clampInt(safeInt(colorMap?.hue) ?: 0, PERCENT_MIN, PERCENT_MAX)
    Integer sat100 = clampInt(intOrDefault(colorMap?.saturation, 100), PERCENT_MIN, PERCENT_MAX)
    // Level is independent of colour and must be preserved, not accepted from the colour command -
    // Hubitat's own built-in "Choose a colour" picker bundles a swatch-specific level with every
    // colour tap (confirmed live: different swatches carried different levels - e.g. red 85%, purple
    // 41%, green 58%), which silently changed brightness as a side effect of picking a colour. Same
    // principle already applied to the Master Switch's bulk colour commands (see sendBulkSetColorOrLevel()).
    // The colour map's level/brightness field is only a last-resort fallback for a device with no
    // level of its own yet.
    Integer lvl = clampInt(intOrDefault(device.currentValue('level'), firstNonNullInt([colorMap?.level, colorMap?.brightness], 100)), PERCENT_MIN, PERCENT_MAX)
    Integer kelvin = clampKelvin(row, safeInt(colorMap?.colorTemperature ?: colorMap?.kelvin) ?: safeInt(device.currentValue('colorTemperature')) ?: 3500)
    Integer durMs = durationMs(duration)
    sendSetColor(row, scalePercentToLifx(hue100), scalePercentToLifx(sat100), scalePercentToLifx(lvl), kelvin, durMs)
    // Colour commands should wake the bulb, matching Hue-style rule behaviour - LIFX tracks power
    // separately from colour, so a colour-only packet won't turn on a bulb that's physically off.
    // The flip side of that contract: a level-0 request must send a real SET_POWER off, since the
    // switch:off event published below would otherwise misrepresent a bulb still powered at 0%.
    if (lvl > 0) {
        sendPowerOnIfNeeded(row, device, durMs)
    } else {
        sendSetPower(row, LIFX_FULL_OFF, durMs)
    }
    try {
        device.sendEvent(name: "hue", value: hue100)
        device.sendEvent(name: "saturation", value: sat100)
        device.sendEvent(name: "level", value: lvl)
        device.sendEvent(name: "colorTemperature", value: kelvin)
        device.sendEvent(name: "colorMode", value: "RGB")
        device.sendEvent(name: "colorName", value: deriveColorName(hue100, sat100, kelvin))
        device.sendEvent(name: "switch", value: lvl > 0 ? "on" : "off")
    } catch (Throwable t) { log.debug "childSetColor() sendEvent failed: ${t.message}" }
    reconcileIfSwitchChanged(switchBefore, lvl > 0 ? "on" : "off")
    // No blocking inline refresh after SET commands - events are updated optimistically.
}

void childSetHue(device, value) {
    if (settings?.traceLogging) log.debug "TRACE childSetHue dni=${device?.deviceNetworkId} ${traceState()}"
    childSetColor(device, [hue: value, saturation: intOrDefault(device.currentValue('saturation'), 100), level: intOrDefault(device.currentValue('level'), 100)], 0)
}

void childSetSaturation(device, value) {
    if (settings?.traceLogging) log.debug "TRACE childSetSaturation dni=${device?.deviceNetworkId} ${traceState()}"
    childSetColor(device, [hue: device.currentValue('hue') ?: 0, saturation: value, level: intOrDefault(device.currentValue('level'), 100)], 0)
}

void childSetInfraredLevel(device, value) {
    if (settings?.traceLogging) log.debug "TRACE childSetInfraredLevel dni=${device?.deviceNetworkId} v=${value} ${traceState()}"
    Map row = rowForManagedChild(device)
    Integer level = clampInt(safeInt(value) ?: 0, PERCENT_MIN, PERCENT_MAX)
    sendLifxToRow(row, LIFX_MSG.LIGHT_SET_INFRARED, u16le(scalePercentToLifx(level)), false, false, "parseChildLifx", 1, 0) // no ACK: nothing reads it
    try { device.sendEvent(name: "IRLevel", value: level) } catch (Throwable t) { log.debug "sendEvent(IRLevel) failed: ${t.message}" }
    try { device.sendEvent(name: "infraredLevel", value: level) } catch (Throwable t) { log.debug "sendEvent(infraredLevel) failed: ${t.message}" }
    // No blocking inline refresh after SET commands - events are updated optimistically.
}

// Resolves a named colour preset (see NAMED_COLORS) to [hue100, saturation100, kelvin] - falls
// back to White for an unrecognised or blank name rather than failing the whole command. Case-
// insensitive and trims whitespace, since Rule Machine's Custom Action has no ENUM/dropdown
// support for custom command parameters (confirmed live - only string/number/decimal are
// offered), so this value is always typed by hand rather than picked from a list.
List<Integer> resolveNamedColor(String name) {
    String key = (name ?: "").toString().trim()
    return NAMED_COLORS[key] ?: (NAMED_COLORS.find { k, v -> k.equalsIgnoreCase(key) }?.value as List<Integer>) ?: NAMED_COLORS["White"]
}

// Optional speed override, typed as a plain number of seconds in a STRING field (see the
// BREATHE_PERIOD_MS comment for why STRING rather than NUMBER). Blank or unparseable falls back
// to the given default; clamped to a sane range either way.
Integer resolvePeriodMs(String secondsText, Integer defaultMs) {
    String text = secondsText?.trim()
    if (!text) return defaultMs
    try {
        BigDecimal seconds = new BigDecimal(text)
        if (seconds <= 0G) return defaultMs
        // Clamp in BigDecimal space before converting to Integer - BigDecimal.intValue() silently
        // truncates/wraps on overflow instead of throwing, so an extreme input could otherwise
        // produce an unpredictable (even negative) value before clampInt() ever got a chance to act.
        BigDecimal ms = (seconds * 1000G).min(60000G).max(200G)
        return clampInt(ms.intValue(), 200, 60000)
    } catch (NumberFormatException ignored) {
        return defaultMs
    }
}

// Optional brightness override (0-100%), typed as a plain number in a STRING field for the same
// reason speed is (see resolvePeriodMs). Blank or unparseable falls back to full brightness.
Integer resolveBrightnessPercent(String percentText) {
    Integer pct = safeInt(percentText)
    if (pct == null) return 100
    return clampInt(pct, PERCENT_MIN, PERCENT_MAX)
}

private void runColorEffect(Map row, device, String baseColorName, String targetColorName, Integer periodMs, Integer waveform, Integer baseBrightness, Integer targetBrightness) {
    if (!row?.ip) {
        log.debug "runColorEffect: no row/IP for ${device?.displayName} - nothing sent."
        return
    }
    String switchBefore = childSwitchValue(device)
    List<Integer> base = resolveNamedColor(baseColorName)
    List<Integer> target = resolveNamedColor(targetColorName)
    Integer baseKelvin = clampKelvin(row, base[2])
    Integer baseLevel = intOrDefault(baseBrightness, 100)
    Integer targetLevel = intOrDefault(targetBrightness, 100)
    sendSetColor(row, scalePercentToLifx(base[0]), scalePercentToLifx(base[1]), scalePercentToLifx(baseLevel), baseKelvin, 0)
    // A waveform visits both endpoints, so a 0% base with a brighter target (fading in from off)
    // still needs power-on - only skip it when the bulb is meant to stay dark the whole cycle.
    if (baseLevel > 0 || targetLevel > 0) sendPowerOnIfNeeded(row, device, 0)
    List<Integer> payload = buildWaveformPayload(
        scalePercentToLifx(target[0]), scalePercentToLifx(target[1]),
        scalePercentToLifx(targetLevel), clampKelvin(row, target[2]), periodMs, waveform)
    sendLifxToRow(row, LIFX_MSG.LIGHT_SET_WAVEFORM, payload, false, false, "parseChildLifx", 1, 0)
    // Every other command handler publishes an optimistic event after sending its packets -
    // this one didn't, so Hubitat's own switch/colour attributes stayed stale (e.g. "off") even
    // though the bulb was genuinely powered on and actively running the effect, since
    // sendPowerOnIfNeeded() only sends the LIFX packet and never updates tracked state itself.
    try {
        device?.sendEvent(name: "hue", value: base[0])
        device?.sendEvent(name: "saturation", value: base[1])
        device?.sendEvent(name: "level", value: baseLevel)
        device?.sendEvent(name: "colorTemperature", value: baseKelvin)
        device?.sendEvent(name: "colorMode", value: "RGB")
        device?.sendEvent(name: "colorName", value: deriveColorName(base[0], base[1], baseKelvin))
        // Either endpoint being bright enough to have triggered power-on above counts as "on" -
        // and a bulb that was already on before the effect started shouldn't flip to "off" here
        // just because this particular effect's base level happens to be 0.
        boolean effectOn = baseLevel > 0 || targetLevel > 0 || switchBefore == 'on'
        device?.sendEvent(name: "switch", value: effectOn ? "on" : "off")
    } catch (Throwable t) { log.debug "runColorEffect() sendEvent failed: ${t.message}" }
    // Marks this device so Off knows to cancel the waveform (see EFFECT_RESET_LEVEL) before
    // powering off, instead of leaving it to silently resume next time the light is turned on.
    try { device?.updateDataValue("effectActive", "true") } catch (Throwable t) { log.debug "runColorEffect() updateDataValue failed: ${t.message}" }
    reconcileIfSwitchChanged(switchBefore, (baseLevel > 0 || targetLevel > 0 || switchBefore == 'on') ? "on" : "off")
}

void childBreathe(device, baseColorName, targetColorName, speedSeconds = null, baseBrightness = null, targetBrightness = null) {
    if (settings?.traceLogging) log.debug "TRACE childBreathe dni=${device?.deviceNetworkId} ${traceState()}"
    Integer periodMs = resolvePeriodMs(speedSeconds as String, BREATHE_PERIOD_MS)
    runColorEffect(rowForManagedChild(device), device, baseColorName as String, targetColorName as String, periodMs, WAVEFORM_SINE,
        resolveBrightnessPercent(baseBrightness as String), resolveBrightnessPercent(targetBrightness as String))
}

void childPulse(device, baseColorName, targetColorName, speedSeconds = null, baseBrightness = null, targetBrightness = null) {
    if (settings?.traceLogging) log.debug "TRACE childPulse dni=${device?.deviceNetworkId} ${traceState()}"
    Integer periodMs = resolvePeriodMs(speedSeconds as String, PULSE_PERIOD_MS)
    runColorEffect(rowForManagedChild(device), device, baseColorName as String, targetColorName as String, periodMs, WAVEFORM_PULSE,
        resolveBrightnessPercent(baseBrightness as String), resolveBrightnessPercent(targetBrightness as String))
}

void childRefresh(device) {
    if (settings?.traceLogging) log.debug "TRACE childRefresh dni=${device?.deviceNetworkId} ${traceState()}"
    // Returns at once: nothing here sleeps in the caller (Rule Machine, dashboard, Google Home).
    // Before 1.6.12 this slept 80-160 ms and also sent GET_POWER, which only repeated the power
    // value LightState already carries - one more packet and one more parse execution per refresh.
    Map row = rowForManagedChild(device)
    sendLifxToRow(row, LIFX_MSG.LIGHT_GET, [], false, true, "parseChildLifx", 1, 0)         // response requested
    if (truthy(row.hasIr)) {
        // The infrared query follows shortly on a scheduled call rather than a sleep. overwrite:
        // false so refreshing several IR lights together queues one query for each of them.
        String dni = device?.deviceNetworkId?.toString()
        if (dni) runInMillis(REFRESH_INFRARED_DELAY_MS, "childRefreshInfrared", [overwrite: false, data: [dni: dni]])
    }
}

@SuppressWarnings("unused")
void childRefreshInfrared(Map data) {
    if (settings?.traceLogging) log.debug "TRACE childRefreshInfrared dni=${data?.dni} ${traceState()}"
    def child = data?.dni ? getChildDevice(data.dni.toString()) : null
    if (!child) return
    Map row = rowForManagedChild(child)
    sendLifxToRow(row, LIFX_MSG.LIGHT_GET_INFRARED, [], false, true, "parseChildLifx", 1, 0) // response requested
}

void sendSetPower(Map row, Integer power, Integer durationMs = 0) {
    // Same fast packet path as the aggregate group. This matters when a Hubitat group
    // calls every child on/off individually; each child now emits one lightweight UDP
    // packet instead of a multi-candidate ACK command.
    sendFastUdpToIp(row, LIFX_MSG.LIGHT_SET_POWER, buildSetPowerPayload(power, durationMs))
}

void sendSetColor(Map row, Integer hue, Integer saturation, Integer brightness, Integer kelvin, Integer durationMs = 0) {
    List<Integer> payload = buildHsbkPayload(hue, saturation, brightness, clampKelvin(row, kelvin ?: 3500), durationMs)
    // No ACK requested: nothing reads it, and each ACK came back as one more app execution.
    sendLifxToRow(row, LIFX_MSG.LIGHT_SET_COLOR, payload, false, false, "parseChildLifx", 1, 0)
}

// repeatPauseMs is kept for callers' signatures but no longer sleeps: no caller asks for more than
// one send, and a sleep here would hold up whatever command handler called this.
void sendLifxToRow(Map row, Integer messageType, List<Integer> payload = [], Boolean ackRequested = false, Boolean responseRequired = false, String callback = "parseChildLifx", Integer repeats = 1, Integer repeatPauseMs = 0) {
    if (!row?.ip) return
    List<String> targets = controlUidCandidatesForRow(row)
    if (!targets) return
    Integer port = safeInt(row.port) ?: LIFX_PORT
    Integer count = clampInt(repeats ?: 1, 1, 3)
    // Only a packet whose reply is read waits for one. A fire-and-forget command (no ACK, no
    // response) is sent the same way as the fast on/off path: no callback, response ignored and a
    // 1-second socket timeout, instead of a 4-second wait for a reply nobody reads.
    Boolean awaitsReply = (ackRequested == true) || (responseRequired == true)
    Map options = [
        type: hubitat.device.HubAction.Type.LAN_TYPE_UDPCLIENT,
        destinationAddress: "${row.ip}:${port}".toString(),
        encoding: hubitat.device.HubAction.Encoding.HEX_STRING,
        ignoreWarning: true,
        parseWarning: false
    ]
    if (awaitsReply) {
        options.timeout = 4
        options.callback = callback
    } else {
        options.ignoreResponse = true
        options.timeout = 1
    }

    targets.each { target ->
        String packet = buildLifxPacketForTarget(messageType, payload ?: [], target.toString(), false, ackRequested == true, responseRequired == true)
        for (int i = 0; i < count; i++) {
            sendHubCommand(new hubitat.device.HubAction(packet, hubitat.device.Protocol.LAN, [:] + options))
        }
    }
}

@SuppressWarnings("unused")
def parseChildLifx(response) {
    if (settings?.traceLogging) log.debug "TRACE parseChildLifx ${traceState()}"
    Map parsed = parseLifxResponse(response)
    if (!parsed || parsed.error) return
    // Decide from the message type alone whether there is anything to do, before reading the saved
    // device table or looking up the light: an ACK, or any type this handler does not act on, used
    // to cost a full lookup first and then do nothing.
    Integer msgType = parsed.type as Integer
    if (msgType == LIFX_MSG.ACK) return // LIFX acknowledgement for SET workflows
    if (!(msgType in [LIFX_MSG.LIGHT_STATE, LIFX_MSG.LIGHT_STATE_POWER, LIFX_MSG.LIGHT_STATE_INFRARED])) return

    String sourceMac = normaliseMac(parsed.sourceMac ?: parsed.mac ?: parsed.target)
    String protocolTargetUid = normaliseMac(parsed.target ?: parsed.protocolTarget ?: parsed.mac)
    Map curated = curatedRowsOnce()
    Map match = findCuratedMatchForLanUid(sourceMac, curated)
    if (!match && protocolTargetUid) match = findCuratedMatchForControlUid(protocolTargetUid, curated)
    Map row = match?.curated as Map
    def child = row ? getChildDevice(childDniForRow(row)) : null
    if (!child) {
        // Curated row lookup failed (e.g. after Clear all Data) - fall back to matching directly
        // against installed child devices' own persisted identity, so refresh/state responses for
        // already-installed devices keep working even if the saved device table is gone.
        child = managedLifxLightChildren().find { c ->
            String lan = normalisedUid(childDataValue(c, "lanUid") ?: childDataValue(c, "uid"))
            String control = normalisedUid(childDataValue(c, "controlUid") ?: childDataValue(c, "protocolTargetUid"))
            (lan && lan == sourceMac) || (control && control == protocolTargetUid)
        }
        if (child) row = rowForManagedChild(child)
    }
    if (!child) return

    try {
        if (msgType == LIFX_MSG.LIGHT_STATE) {
            Map light = parseLightState(parsed.payloadHex)
            Integer hue100 = scaleDown100(light.hue ?: 0)
            Integer saturation = scaleDown100(light.saturation ?: 0)
            Integer kelvin = (light.kelvin ?: 3500) as Integer
            // "label" reflects Hubitat's own local naming (see childLabelForRow()), set at child
            // creation/rename time - the physical bulb's raw label is intentionally not synced
            // back on refresh, since that would silently overwrite a user's local rename.
            String switchBefore = childSwitchValue(child)
            String switchNow = ((light.power ?: 0) as Integer) > 0 ? "on" : "off"
            child.sendEvent(name: "switch", value: switchNow)
            child.sendEvent(name: "level", value: scaleDown100(light.brightness ?: 0))
            // Mono White declares neither ColorControl nor ColorTemperature, and Tunable White
            // declares ColorTemperature but not ColorControl - only emit the events a device's
            // driver actually declares a capability for.
            if (rowIsColourCapable(row)) {
                child.sendEvent(name: "hue", value: hue100)
                child.sendEvent(name: "saturation", value: saturation)
            }
            if (rowSupportsColorTemperature(row)) {
                child.sendEvent(name: "colorTemperature", value: kelvin)
            }
            // A LightState response is the only place colorMode/colorName can be reconciled with the
            // bulb's actual reported state - without this, a light recoloured outside Hubitat (e.g.
            // from the LIFX app or a physical control) kept a stale colorMode/colorName, and the next
            // brightness-only command would then desaturate it back to white.
            if (rowIsColourCapable(row)) {
                child.sendEvent(name: "colorMode", value: saturation > 0 ? "RGB" : "CT")
                child.sendEvent(name: "colorName", value: deriveColorName(hue100, saturation, kelvin))
            }
            // A LightState response can reflect a power change made outside Hubitat too (a routine
            // refresh/poll uses LIGHT_GET, not LIGHT_GET_POWER) - reconcile the Master Switch
            // aggregate here as well, matching what the LIGHT_STATE_POWER branch below already does.
            // Only when the light's switch actually changed: a refresh that confirms what Hubitat
            // already shows has nothing to bring along.
            reconcileIfSwitchChanged(switchBefore, switchNow)
        } else if (msgType == LIFX_MSG.LIGHT_STATE_POWER) {
            Integer power = leU16(parsed.payloadHex, 0)
            String switchBefore = childSwitchValue(child)
            String switchNow = power > 0 ? "on" : "off"
            child.sendEvent(name: "switch", value: switchNow)
            // A power-state response can reflect a change made outside Hubitat (LIFX app,
            // physical switch, another controller) - reconcile the Master Switch aggregate too.
            reconcileIfSwitchChanged(switchBefore, switchNow)
        } else if (msgType == LIFX_MSG.LIGHT_STATE_INFRARED) {
            Integer ir = leU16(parsed.payloadHex, 0)
            Integer irLevel = scaleDown100(ir)
            child.sendEvent(name: "IRLevel", value: irLevel)
            child.sendEvent(name: "infraredLevel", value: irLevel)
        }
    } catch (Throwable t) {
        log.warn "LIFX child parse error: ${t.message}"
    }
}

Map parseLightState(String payloadHex) {
    if (!payloadHex || payloadHex.size() < 88) return [:]
    [
        hue: leU16(payloadHex, 0),
        saturation: leU16(payloadHex, 4),
        brightness: leU16(payloadHex, 8),
        kelvin: leU16(payloadHex, 12),
        power: leU16(payloadHex, 20),
        label: officialDeviceName(decodeLabel(payloadHex.substring(24)))
    ]
}

String buildLifxPacketForTarget(Integer messageType, List<Integer> payload, String targetHex, Boolean tagged, Boolean ackRequested, Boolean responseRequired) {
    Integer size = 36 + (payload?.size() ?: 0)
    List<Integer> bytes = []
    bytes += u16le(size)
    Integer flags = 0x0400 | 0x1000
    if (tagged) flags = flags | 0x2000
    bytes += u16le(flags)
    bytes += u32le(0x47544842)
    if (tagged) {
        bytes += [0,0,0,0,0,0,0,0]
    } else {
        List targetBytes = hexToBytes(targetHex ?: "").take(8)
        while (targetBytes.size() < 8) targetBytes << 0
        bytes += targetBytes
    }
    bytes += [0,0,0,0,0,0]
    Integer responseFlags = (ackRequested ? 0x02 : 0x00) | (responseRequired ? 0x01 : 0x00)
    bytes += [responseFlags]
    bytes += [nextSequence()]
    bytes += [0,0,0,0,0,0,0,0]
    bytes += u16le(messageType)
    bytes += [0,0]
    if (payload) bytes += payload
    return bytesToHex(bytes)
}

Integer scalePercentToLifx(value) {
    Integer v = clampInt(safeInt(value) ?: 0, PERCENT_MIN, PERCENT_MAX)
    return Math.round((v * 65535.0d) / 100.0d) as Integer
}

Integer scaleDown100(value) {
    try { return Math.round(((value as Integer) * 100.0d) / 65535.0d) as Integer } catch (Throwable t) { log.debug "scaleDown100() failed: ${t.message}"; return 0 }
}

Integer durationMs(value) {
    if (value == null) return 0
    try {
        // Clamp in BigDecimal space before the narrowing Integer cast - the previous Math.round()
        // returned a long, and casting an out-of-range long to Integer silently wraps instead of
        // throwing, same failure mode as the resolvePeriodMs() overflow fixed in 1.5.8.
        BigDecimal ms = (value as BigDecimal) * 1000G
        return ms.max(0G).min(new BigDecimal(Integer.MAX_VALUE)).intValue()
    } catch (Throwable t) {
        log.debug "durationMs() failed: ${t.message}"
        return 0
    }
}

Integer clampInt(Integer v, Integer lo, Integer hi) {
    return Math.max(lo, Math.min(hi, v))
}

Integer clampKelvin(Map row, value) {
    Integer minK = safeInt(row?.minKelvin) ?: 1500
    Integer maxK = safeInt(row?.maxKelvin) ?: 9000
    Integer k = safeInt(value) ?: 3500
    if (maxK < minK) { Integer tmp = minK; minK = maxK; maxK = tmp }
    return clampInt(k, minK, maxK)
}

// ---------------- UI rendering ----------------

// Shared by statusHtml() (the full Advanced status block) and the main page's live discovery
// message, so the same red/green/grey phase line shows in both places instead of only being
// visible after expanding Advanced - without it there, discovery running >2-3 minutes can look
// like the app has hung, when phase is actually progressing normally.
String phaseHtml() {
    String colour = ((atomicState.status ?: "idle") == "complete") ? "#008000" : (((atomicState.status ?: "idle") in ["validating", "cloud", "broadcast", "sweep"]) ? "#cc0000" : "#777777")
    return "<div style='font-weight:bold;color:${colour}'>${html(atomicState.phase ?: 'Idle')}</div>"
}

// Which of the DISCOVERY_STEP_COUNT steps in the full worst-case chain we're currently on, or
// null if no discovery run is in flight. Most runs finish early via allExpectedFound() and never
// reach the later steps - that's expected, not a bug in this numbering.
Integer discoveryStepIndex() {
    if (!isDiscoveryRunning()) return null
    switch (atomicState.status ?: "idle") {
        case "validating": return 1
        case "cloud":
        case "starting-lan": return 2
        case "broadcast": return (atomicState.broadcastStage == "second") ? 5 : 3
        case "sweep":
            String kind = atomicState.sweepKind
            if (kind == "fast") return 4
            if (kind == "retry") return (safeInt(atomicState.sweepPass) == 2) ? 7 : 6
            if (kind == "slow") return 8
            return null
        default: return null
    }
}

// Rough, honestly-labelled estimate only - discovery moves through steps of uneven, variable
// length (a slow Cloud API response, an early allExpectedFound() exit skipping later steps
// entirely, etc. all shift real timing), so this is never meant to be a precise measure, just a
// better sense of progress than the phase text alone. Starts at 0% on step 1, not partway in.
// Only meaningful while a run is in flight - null once idle, complete, or in an error/stopped state.
Integer estimatedDiscoveryPercent() {
    Integer step = discoveryStepIndex()
    if (step == null) return null
    Integer bandFrom = Math.floor(((step - 1) * 100.0) / DISCOVERY_STEP_COUNT).toInteger()
    Integer bandTo = Math.floor((step * 100.0) / DISCOVERY_STEP_COUNT).toInteger()
    Integer within = 0
    if (atomicState.status == "broadcast") within = broadcastElapsedPercent()
    else if (atomicState.status == "sweep") within = sweepWithinPercent()
    return bandPercent(bandFrom, bandTo, within)
}

// The plain-language progress line Gordon asked for - no brackets, shown in blue, distinct from
// the technical red/green/grey phase text above it. Empty string (nothing rendered) outside an
// active discovery run, same convention as phaseHtml().
String discoveryStepHtml() {
    Integer step = discoveryStepIndex()
    if (step == null) return ""
    Integer pct = estimatedDiscoveryPercent() ?: 0
    return "<div style='color:#0066cc'>Discovery steps at ${pct}% complete, now on step ${step} of ${DISCOVERY_STEP_COUNT}</div>"
}

// How far through the current broadcast phase's time window we are, 0-100.
Integer broadcastElapsedPercent() {
    Long until = (atomicState.broadcastUntil ?: 0L) as Long
    Long remaining = Math.max(0L, until - now())
    Long elapsed = Math.max(0L, BROADCAST_DURATION_MS - remaining)
    Integer pct = Math.floor((elapsed * 100.0) / BROADCAST_DURATION_MS).toInteger()
    return Math.min(100, Math.max(0, pct))
}

// How far through the current sweep pass's host list we are, 0-100.
Integer sweepWithinPercent() {
    Map stats = atomicState.stats ?: emptyStats()
    Integer sent = (stats.sweepSent ?: 0) as Integer
    Integer total = (stats.sweepTotal ?: 0) as Integer
    if (total <= 0) return 0
    Integer pct = Math.floor((sent * 100.0) / total).toInteger()
    return Math.min(100, Math.max(0, pct))
}

// Maps a 0-100 "how far through this sub-phase" fraction onto its overall [from, to] percentage band.
Integer bandPercent(Integer from, Integer to, Integer withinPercent) {
    Integer within = withinPercent ?: 0
    return from + Math.floor(((to - from) * within) / 100.0).toInteger()
}

String statusHtml() {
    updateMatchStats()
    Map stats = atomicState.stats ?: emptyStats()
    Integer savedRows = curatedRowCount()
    Integer rowsWithIp = curatedWithIpCount()
    Integer rowsMissingIp = Math.max(0, savedRows - rowsWithIp)
    return phaseHtml() +
        discoveryStepHtml() +
        "<b>Status:</b> ${html(atomicState.status ?: 'idle')}<br/>" +
        "<b>Cloud status:</b> ${html(atomicState.cloudStatus ?: 'not tested')}<br/>" +
        "<b>Saved curated rows:</b> ${savedRows}<br/>" +
        "<b>Device rows with IP:</b> ${rowsWithIp} / ${savedRows}<br/>" +
        "<b>Device rows missing IP:</b> ${rowsMissingIp}<br/>" +
        "<b>LAN-only devices:</b> ${stats.lanOnly ?: 0}<br/>" +
        "<b>First broadcast pulses:</b> ${stats.broadcastPulses ?: 0}<br/>" +
        "<b>Second broadcast pulses:</b> ${stats.secondBroadcastPulses ?: 0}<br/>" +
        "<b>Sweep phase:</b> ${html((atomicState.sweepKind ?: '').toString())} ${atomicState.sweepPass ?: ''} at ${atomicState.sweepPauseMs ?: ''} ms/host<br/>" +
        "<b>Sweep sent:</b> ${stats.sweepSent ?: 0} / ${stats.sweepTotal ?: 0}<br/>" +
        "<b>Sweep skipped:</b> ${stats.sweepSkipped ?: 0}<br/>" +
        "<b>LAN responses:</b> service ${stats.service ?: 0}, version ${stats.version ?: 0}, raw ${stats.rawResponses ?: 0}, errors ${stats.errors ?: 0}"
}

String curatedTableHtml() {
    Map curated = atomicState.curatedRows ?: [:]
    if (!curated) return "No saved curated rows yet. Run Cloud discovery, or run LAN discovery to build LAN-only rows."

    List rows = curated.values().collect { it as Map }.sort { a, b ->
        Integer cmp = compareByIp((a as Map).ip as String, (b as Map).ip as String)
        if (cmp != 0) return cmp
        return compareUid((a as Map).id ?: (a as Map).uid, (b as Map).id ?: (b as Map).uid)
    }

    StringBuilder b = new StringBuilder()
    b << tableOpenHtml()
    b << "<tr>"
    Map curatedHeaderKeys = ["Cloud ID":"uid", "Cloud Name":"label", "Cloud connected":"connected", "Local name":"localName", "IP address":"ip", "Last seen":"lastSeen"]
    ["Cloud ID", "Cloud Name", "Cloud connected", "Local name", "IP address", "Last seen", "Group", "Product", "Firmware", "WiFi Signal", "Driver Capabilities", "Current Status"].eachWithIndex { h, idx ->
        b << headerCell(h, idx, curatedHeaderKeys[h])
    }
    b << "</tr>"
    rows.each { r ->
        b << "<tr>"
        b << cell(r.id ?: r.uid, 0, "uid")
        b << cell(r.label, 1, "label")
        b << cell(r.connected == null ? "" : r.connected, null, "connected")
        b << cell(localNameForRow(r), 1, "localName")
        b << cell(r.ip, 2, "ip")
        b << cell(curatedLastSeen(r), 3, "lastSeen")
        b << cell(r.groupName, 4)
        String productDisplay = r.productName ?: r.productIdentifier ?: (r.lanProduct ? "LAN product ${r.lanProduct}" : "")
        b << cell(productDisplay, 5)
        b << cell(r.firmwareVersion ?: "")
        // Default to dBm unless explicitly flagged otherwise - a row whose wifiRssi was cached by
        // pre-1.6.3 code has no wifiRssiKind at all (that field didn't exist yet), and every one of
        // those cached values is a genuine dBm reading, not the rare alternate quality-band encoding.
        b << cell(r.wifiRssi != null ? (r.wifiRssiKind == "quality" ? "${r.wifiRssi} (signal quality)" : "${r.wifiRssi} dBm") : "")
        b << cell(r.driverMode ?: cloudDriverMode(r), 7)
        b << cell(r.status ?: (r.ip ? "LAN IP saved" : "LAN IP missing"), 9)
        b << "</tr>"
    }
    b << "</table></div>"
    return b.toString()
}

String cloudTableHtml() {
    Map cloud = atomicState.cloudLights ?: [:]
    if (!cloud) return "No cloud lights loaded yet."
    StringBuilder b = new StringBuilder()
    b << tableOpenHtml()
    b << "<tr>"
    Map cloudHeaderKeys = ["UID":"uid", "Label":"label", "IP address":"ip", "Last seen":"lastSeen", "Connected":"connected"]
    ["UID", "Label", "IP address", "Last seen", "Group", "Product", "Capabilities", "Driver mode", "Connected", "Status"].eachWithIndex { h, idx ->
        b << headerCell(h, idx, cloudHeaderKeys[h])
    }
    b << "</tr>"
    Map curated = atomicState.curatedRows ?: [:]
    cloud.values().sort { a, c ->
        Map ca = curated[normaliseCloudId(a.id)] as Map
        Map cc = curated[normaliseCloudId(c.id)] as Map
        Integer cmp = compareByIp(ca?.ip as String, cc?.ip as String)
        if (cmp != 0) return cmp
        return compareUid(a.id, c.id)
    }.each { light ->
        Map d = curated[normaliseCloudId(light.id)] as Map ?: [:]
        Map l = light as Map
        b << "<tr>"
        b << cell(light.id, 0, "uid")
        b << cell(light.label, 1, "label")
        b << cell(d.ip ?: "", 2, "ip")
        b << cell(formatDateTime(light.lastSeenCloud), 3, "lastSeen")
        b << cell(light.groupName, 4)
        b << cell(light.productName ?: light.productIdentifier, 5)
        b << cell(capabilityFlags(l), 6)
        b << cell(cloudDriverMode(l), 7)
        b << cell(light.connected, null, "connected")
        b << cell(d.ip ? "LAN IP found" : "LAN IP missing", 9)
        b << "</tr>"
    }
    b << "</table></div>"
    return b.toString()
}

String lanTableHtml() {
    Map records = atomicState.records ?: [:]
    if (!records) return "No LAN responses yet."
    StringBuilder b = new StringBuilder()
    b << tableOpenHtml()
    b << "<tr>"
    Map lanHeaderKeys = ["UID":"uid", "Label":"label", "IP address":"ip", "Last seen":"lastSeen", "Expected from cloud":"status"]
    ["UID", "Label", "IP address", "Last seen", "Expected from cloud"].eachWithIndex { h, idx ->
        b << headerCell(h, idx, lanHeaderKeys[h])
    }
    b << "</tr>"
    records.values().sort { a, c ->
        Integer cmp = compareByIp((a as Map).ip as String, (c as Map).ip as String)
        if (cmp != 0) return cmp
        return compareUid((a as Map).mac, (c as Map).mac)
    }.each { dev ->
        b << "<tr>"
        b << cell(dev.mac, 0, "uid")
        b << cell(dev.cloudLabel ?: dev.label ?: "", 1, "label")
        b << cell(dev.ip, 2, "ip")
        b << cell(formatDateTime(dev.lastSeen), 3, "lastSeen")
        b << cell(dev.expectedFromCloud == true ? "yes - ${dev.cloudMatchType ?: 'matched'}" : "no", null, "status")
        b << "</tr>"
    }
    b << "</table></div>"
    return b.toString()
}

String normalisedUid(value) {
    if (value == null) return ""
    return value.toString().replaceAll("[^0-9A-Fa-f]", "").toLowerCase()
}

Integer compareUid(a, b) {
    String aa = normalisedUid(a)
    String bb = normalisedUid(b)
    if (!aa && !bb) return 0
    if (!aa) return 1
    if (!bb) return -1
    return aa <=> bb
}

// Numeric sort key for a dotted-quad IPv4 address so "10.0.0.9" sorts before "10.0.0.10".
// Returns null for blank/malformed values so callers can push those rows to the bottom.
Long ipSortKey(String ip) {
    if (!ip) return null
    List<String> parts = ip.tokenize(".")
    if (parts.size() != 4) return null
    try {
        Long key = 0L
        parts.each { p -> key = (key << 8) | (p.toInteger() & 0xff) }
        return key
    } catch (Throwable t) {
        log.debug "ipSortKey() failed: ${t.message}"
        return null
    }
}

// Ascending IP order with blank/unparsable IPs sorted after every real address.
Integer compareByIp(String ipA, String ipB) {
    Long ka = ipSortKey(ipA)
    Long kb = ipSortKey(ipB)
    if (ka == null && kb == null) return 0
    if (ka == null) return 1
    if (kb == null) return -1
    return ka <=> kb
}

String capabilityFlags(Map light) {
    List out = []
    if (truthy(light.hasColor)) out << "colour"
    if (truthy(light.hasVariableColorTemp)) out << "CT ${light.minKelvin ?: ''}-${light.maxKelvin ?: ''}K".trim()
    if (truthy(light.hasIr)) out << "IR"
    if (truthy(light.hasMultizone)) out << "multizone"
    if (truthy(light.hasMatrix)) out << "matrix"
    if (truthy(light.hasChain)) out << "chain"
    return out ? out.join(', ') : "basic"
}

// ---------------- UID matching helpers ----------------

Map findCuratedMatchForControlUid(String controlUid, Map cloud) {
    String ctrl = normalisedUid(controlUid)
    if (!ctrl || !cloud) return null

    Map exact = cloud[ctrl] as Map
    if (exact) return [cloudId: ctrl, curated: exact, matchType: "control-exact"]

    Map found = cloud.find { k, v -> normalisedUid((v as Map)?.controlUid ?: (v as Map)?.protocolTargetUid ?: (v as Map)?.target) == ctrl }?.value as Map
    if (found) return [cloudId: normalisedUid(found.id ?: found.uid ?: ctrl), curated: found, matchType: "control-target"]
    return null
}

Map findCuratedMatchForLanUid(String lanUid, Map cloud) {
    String lan = normalisedUid(lanUid)
    if (!lan || !cloud) return null

    // 0. A row already matched before has its confirmed lanUid persisted (see the parseLifx()
    // write-back) - prefer that over re-deriving a match every time. Re-deriving via the adjacent-
    // UID heuristic below becomes ambiguous, and therefore fails, once a fleet has enough devices
    // that more than one cloud UID happens to be +-1 of a given LAN MAC - which is close to
    // guaranteed once a household has a handful of LIFX bulbs bought in the same batch with
    // sequential MACs. This was silently wiping a previously-confirmed device's LAN data on every
    // later Discovery run whenever that ambiguity occurred, regardless of the device's own
    // reachability.
    //
    // Some LIFX devices themselves report their identifying MAC two different ways depending on
    // which response type answered (Hubitat's own sourceMac field, "often Cloud UID + 1", vs the
    // LIFX protocol header's target field, "usually the Cloud UID" with no offset - see parseLifx()).
    // lanUidAlt holds whichever of those two flavours isn't the confirmed primary, so a response
    // reporting the other flavour still matches this same row instead of being treated as unmatched
    // or silently overwriting the confirmed primary (which is what created child DNIs are built from).
    Map learned = cloud.find { k, v ->
        Map row = v as Map
        String vLan = normalisedUid(row?.lanUid)
        String vAlt = normalisedUid(row?.lanUidAlt)
        (vLan && vLan == lan) || (vAlt && vAlt == lan)
    }?.value as Map
    if (learned) return [cloudId: normalisedUid(learned.id ?: learned.uid ?: lan), curated: learned, matchType: "learned"]

    // 1. Exact match wins.
    Map exact = cloud[lan] as Map
    if (exact) return [cloudId: lan, curated: exact, matchType: "exact"]

    // 2. Adjacent UID match. Some LIFX devices expose cloud serial and LAN MAC as adjacent values.
    List matches = []
    cloud.each { cloudId, light ->
        String type = uidMatchType(cloudId?.toString(), lan)
        if (type == "cloud+1" || type == "cloud-1") {
            matches << [cloudId: cloudId.toString(), curated: light as Map, matchType: type]
        }
    }

    // Do not guess if more than one adjacent candidate exists - but tell the caller this MAC is
    // still plausibly a cloud device (just not disambiguated yet), as distinct from genuinely
    // matching nothing at all. Callers that fall back to LAN-only tracking on a null match need
    // that distinction so they don't mistake residual ambiguity for a device with no cloud presence.
    if (matches.size() == 1) return matches[0] as Map
    if (matches.size() > 1) return [cloudId: null, curated: null, matchType: "ambiguous"]
    return null
}

String uidMatchType(String cloudUid, String lanUid) {
    String c = normalisedUid(cloudUid)
    String l = normalisedUid(lanUid)
    if (!c || !l) return ""
    if (c == l) return "exact"

    try {
        BigInteger cb = new BigInteger(c, 16)
        BigInteger lb = new BigInteger(l, 16)
        if (lb == cb.add(BigInteger.ONE)) return "cloud+1"
        if (lb == cb.subtract(BigInteger.ONE)) return "cloud-1"
    } catch (Throwable t) {
        log.debug "uidMatchType() failed: ${t.message}"
    }
    return ""
}

String cloudCapability(Map c) {
    if (!c) return "Unknown"
    String product = (c.productName ?: c.productIdentifier ?: "").toString().toLowerCase()
    if (product.contains("day and dusk") || product.contains("white to warm") || product.contains("warm to white")) return "Tunable white light"
    if (product.contains("mini white") || product.contains("filament") || product.contains("white mono")) return "White mono light"
    if (truthy(c.hasIr)) return "Colour light with infrared"
    if (truthy(c.hasMatrix)) return "Matrix/tile colour light"
    if (truthy(c.hasMultizone) || truthy(c.hasChain)) return "Multizone colour light"
    if (truthy(c.hasColor)) return "Colour light"
    if (truthy(c.hasVariableColorTemp)) return "Tunable white light"
    return "White mono light"
}

String cloudDriverMode(Map c) {
    if (!c) return "Unknown"
    String product = (c.productName ?: c.productIdentifier ?: "").toString().toLowerCase()
    if (product.contains("day and dusk") || product.contains("white to warm") || product.contains("warm to white")) return "Switch + level + colour temperature"
    if (product.contains("mini white") || product.contains("filament") || product.contains("white mono")) return "Switch + level"
    if (truthy(c.hasIr)) return "Switch + level + colour + CT + IR"
    if (truthy(c.hasMatrix)) return "Tile/matrix driver later; basic colour fallback"
    if (truthy(c.hasMultizone) || truthy(c.hasChain)) return "Multizone driver later; basic colour fallback"
    if (truthy(c.hasColor)) return "Switch + level + colour + CT"
    if (truthy(c.hasVariableColorTemp)) return "Switch + level + colour temperature"
    return "Switch + level"
}

Boolean truthy(value) {
    if (value == null) return false
    if (value instanceof Boolean) return value
    return value.toString().equalsIgnoreCase("true")
}

// Wrapped in its own scrollable div, since Hubitat's page container otherwise just clips a table
// wider than the screen on mobile with no way to reach the rest of it - this makes it swipeable
// instead, without changing anything about the table's own columns/layout.
String tableOpenHtml() {
    "<div style='overflow-x:auto;-webkit-overflow-scrolling:touch;max-width:100%'><table style='width:auto;border-collapse:collapse;font-size:12px;table-layout:auto;user-select:text'>"
}

// Each <table> auto-sizes its own columns independently, so the same UID/Label/IP/Last seen
// columns can otherwise end up a different width in each table depending on what else that
// table contains, making it hard to visually cross-reference a device between tables. These
// "identity" columns get a fixed width by semantic key instead, shared across all three tables;
// everything else stays auto-sized with a wrap cap for anything unexpectedly long.
String alignedColumnWidth(String key) {
    if (key == "uid") return "width:105px;min-width:105px;max-width:105px;"
    if (key == "label") return "width:165px;min-width:165px;max-width:165px;"
    if (key == "localName") return "width:120px;min-width:120px;max-width:120px;"
    if (key == "ip") return "width:90px;min-width:90px;max-width:90px;"
    if (key == "lastSeen") return "width:90px;min-width:90px;max-width:90px;"
    return ""
}

// Headers are always short, controlled text (unlike cell data, which can be arbitrarily long),
// so they stay on one line rather than wrapping - this also gives the column a sane minimum
// width so short data values (e.g. "3.90") don't leave the header squeezed narrower than itself.
String headerCell(value, Integer index = null, String key = null) {
    String extra = key ? alignedColumnWidth(key) : ""
    "<th style='text-align:left;border:1px solid #ccc;padding:3px;vertical-align:top;user-select:text;white-space:nowrap;${extra}'>${html(value == null ? '' : value.toString())}</th>"
}

String cell(value, Integer index = null, String key = null) {
    String extra = key ? alignedColumnWidth(key) : ""
    "<td style='border:1px solid #ccc;padding:3px;vertical-align:top;overflow:visible;text-overflow:clip;white-space:normal;word-break:break-word;max-width:400px;user-select:text;${extra}'>${html(value == null ? '' : value.toString())}</td>"
}

String html(String s) {
    if (s == null) return ""
    s.replace('&','&amp;').replace('<','&lt;').replace('>','&gt;')
}

String safeMessage(String s) {
    if (!s) return "unknown error"
    s.take(200)
}

String curatedLastSeen(Map row) {
    Long cloudMs = epochMillis(row?.lastSeenCloud)
    Long lanMs = epochMillis(row?.lanLastSeen)
    Long best = Math.max(cloudMs ?: 0L, lanMs ?: 0L)
    return best > 0L ? formatDateTime(best) : ""
}

String formatDateTime(value) {
    Long ms = epochMillis(value)
    if (!ms) return ""
    try { return new Date(ms).format("dd-MMM HH:mm", location.timeZone) } catch (Throwable t) { log.debug "formatDateTime() failed: ${t.message}"; return "" }
}

Long epochMillis(value) {
    if (!value) return 0L
    // Trying several representations/formats in turn is expected, normal control flow here
    // (LIFX Cloud timestamps and locally-recorded millis are both passed through this same
    // helper) - only the final, total failure is worth a log line, not each interim attempt.
    if (value instanceof Number) return (value as Long)

    String s = value.toString()?.trim()
    if (!s) return 0L

    try { return (s as Long) } catch (Throwable ignored) { }

    List patterns = [
        "yyyy-MM-dd'T'HH:mm:ss.SSSX",
        "yyyy-MM-dd'T'HH:mm:ssX",
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd HH:mm:ss"
    ]

    for (String pattern : patterns) {
        try {
            def parser = new java.text.SimpleDateFormat(pattern)
            parser.setTimeZone(java.util.TimeZone.getTimeZone("UTC"))
            return parser.parse(s).time
        } catch (Throwable ignored) { }
    }

    log.debug "epochMillis() could not parse '${s}' with any known format"
    return 0L
}

// ---------------- Product fallback capability mapping ----------------

String capabilityForProduct(value) {
    Integer p = safeInt(value)
    if (p == null) return "Unknown"
    if (p in [31,32,38,56]) return "Multizone colour light"
    if (p in [55]) return "Matrix/tile colour light"
    if (p in [10,11,18,19,51,61,66,82,85,87,88,100,101]) return "White mono light"
    if (p in [39,50,60,81,96]) return "Tunable white light"
    if (p in [29,30,45,46,64,65,109,110,111]) return "Colour light with infrared"
    if (p in [1,3,20,22,27,28,36,37,40,43,44,49,52,57,59,62,63,68,91,92,93,94,97,98,99,112,130,182]) return "Colour light"
    return "Unknown LIFX product - generic light"
}

String driverModeForProduct(value) {
    Integer p = safeInt(value)
    if (p == null) return "Unknown"
    if (p in [31,32,38,56]) return "Multizone driver later; basic colour fallback"
    if (p in [55]) return "Tile/matrix driver later; basic colour fallback"
    if (p in [10,11,18,19,51,61,66,82,85,87,88,100,101]) return "Switch + level"
    if (p in [39,50,60,81,96]) return "Switch + level + colour temperature"
    if (p in [29,30,45,46,64,65,109,110,111]) return "Switch + level + colour + CT + IR"
    // An unmapped product ID is a genuine unknown (a future product, or even a non-light LIFX
    // device) - don't guess full colour+CT capability from nothing. "Unknown" doesn't match any
    // of driverTypeForRow()'s hasRealColour/ctOnly substrings, so it falls through to that
    // function's own conservative final fallback (White Mono) instead of being promoted to Colour.
    return "Unknown"
}

Integer safeInt(value) {
    try { return value == null ? null : (value as Integer) } catch (Throwable t) { log.debug "safeInt() failed: ${t.message}"; return null }
}

// Groovy's ?: treats 0 as falsy, so `safeInt(x) ?: N` silently replaces an explicit 0 with N
// whenever N != 0. These null-aware variants only fall back when the value is genuinely absent
// or unparseable, so a real 0 (e.g. saturation 0, level 0) is preserved.
Integer intOrDefault(value, Integer fallback) {
    Integer parsed = safeInt(value)
    return parsed == null ? fallback : parsed
}

Integer firstNonNullInt(List values, Integer fallback) {
    for (v in values) {
        Integer parsed = safeInt(v)
        if (parsed != null) return parsed
    }
    return fallback
}

// ---------------- Packet construction ----------------

void sendLifx(String ip, Integer messageType) {
    if (!ip) return
    String packet = buildLifxPacket(messageType)
    sendHubCommand(new hubitat.device.HubAction(
        packet,
        hubitat.device.Protocol.LAN,
        [
            type: hubitat.device.HubAction.Type.LAN_TYPE_UDPCLIENT,
            destinationAddress: "${ip}:${LIFX_PORT}",
            encoding: hubitat.device.HubAction.Encoding.HEX_STRING,
            ignoreWarning: true,
            parseWarning: false,
            timeout: 4,
            callback: "parseLifx"
        ]
    ))
}

String buildLifxPacket(Integer messageType) {
    List<Integer> bytes = []
    bytes += u16le(36)
    bytes += [0x00, 0x34]       // protocol 1024, addressable + tagged
    bytes += u32le(0x47544842)  // arbitrary source
    bytes += [0,0,0,0,0,0,0,0]  // zero target
    bytes += [0,0,0,0,0,0]
    bytes += [0x01]             // response required
    bytes += [nextSequence()]
    bytes += [0,0,0,0,0,0,0,0]
    bytes += u16le(messageType)
    bytes += [0,0]
    return bytesToHex(bytes)
}

Integer nextSequence() {
    // Not read back anywhere for response correlation, so it is not persisted at all: a counter
    // seeded from the clock and kept for this execution only. Persisting it in `state` made every
    // light command write the app's whole state back at the end of its execution.
    if (sequenceThisRun == null) sequenceThisRun = (now() & 0xff) as Integer
    Integer seq = sequenceThisRun & 0xff
    sequenceThisRun = (seq + 1) & 0xff
    return seq
}

// ---------------- Network/helpers ----------------

// Returns the normalised (trailing-dot) subnet prefix if `value` looks like a genuinely valid one -
// three dot-separated octets, each 0-255 - or null otherwise. Shared by hubSubnet() (the actual
// runtime fallback) and the Advanced page's live validation message, so the two checks can never drift apart.
String normalisedSubnetPrefix(value) {
    String trimmed = value?.toString()?.trim()
    if (!trimmed) return null
    String candidate = trimmed.endsWith(".") ? trimmed : "${trimmed}."
    if (!(candidate ==~ /^(\d{1,3}\.){3}$/)) return null
    for (String octet in candidate[0..-2].split(/\./)) {
        Integer n = safeInt(octet)
        if (n == null || n < 0 || n > 255) return null
    }
    return candidate
}

String hubSubnet() {
    try {
        // Hubitat's app API doesn't expose the hub's actual subnet mask, so auto-detection below
        // always assumes a /24 - this override exists for the genuine exception (a larger network,
        // a different VLAN, etc.) without pretending to auto-detect something the platform can't tell us.
        String raw = subnetPrefixOverride?.toString()?.trim()
        if (raw) {
            String override = normalisedSubnetPrefix(raw)
            if (override) return override
            log.warn "subnetPrefixOverride '${raw}' doesn't look like a valid subnet prefix (expected e.g. 192.168.1., each number 0-255) - falling back to automatic detection."
        }
        String hubIp = location.hubs[0]?.localIP ?: location.hub?.localIP
        def m = hubIp =~ /^(\d{1,3}\.\d{1,3}\.\d{1,3})\.\d{1,3}$/
        if (m) return "${m[0][1]}."
    } catch (Throwable t) { log.debug "hubSubnet() failed: ${t.message}" }
    return null
}

List broadcastTargets() {
    String subnet = hubSubnet()
    List out = ["255.255.255.255"]
    if (subnet) out << "${subnet}255"
    return out.unique()
}

String normaliseMac(value) {
    if (!value) return ""
    String s = value.toString().replaceAll("[^0-9A-Fa-f]", "").toLowerCase()
    return s.size() >= 12 ? s.substring(0, 12) : s
}


List<Integer> hexToBytes(String hex) {
    if (!hex) return []
    return hex.replaceAll("\\s", "").split("(?<=\\G.{2})").findAll { it }.collect { Integer.parseInt(it, 16) }
}

List<Integer> u16le(Integer v) { [v & 0xff, (v >> 8) & 0xff] }
List<Integer> u32le(Long v) { [(v) & 0xff, (v >> 8) & 0xff, (v >> 16) & 0xff, (v >> 24) & 0xff] as List<Integer> }
List<Integer> f32le(Float v) { u32le(Float.floatToIntBits(v ?: 0f) as Long) }

Integer leU16(String hex, Integer offset) {
    if (!hex || hex.size() < offset + 4) return 0
    Integer b0 = Integer.parseInt(hex.substring(offset, offset + 2), 16)
    Integer b1 = Integer.parseInt(hex.substring(offset + 2, offset + 4), 16)
    return b0 | (b1 << 8)
}

Long leU32(String hex, Integer offset) {
    if (!hex || hex.size() < offset + 8) return 0L
    Long b0 = Long.parseLong(hex.substring(offset, offset + 2), 16)
    Long b1 = Long.parseLong(hex.substring(offset + 2, offset + 4), 16)
    Long b2 = Long.parseLong(hex.substring(offset + 4, offset + 6), 16)
    Long b3 = Long.parseLong(hex.substring(offset + 6, offset + 8), 16)
    return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24)
}

Float leFloat32(String hex, Integer offset) {
    Long bits = leU32(hex, offset)
    return Float.intBitsToFloat(bits.intValue())
}

Long leU64(String hex, Integer offset) {
    if (!hex || hex.size() < offset + 16) return 0L
    BigInteger value = BigInteger.ZERO
    for (int i = 7; i >= 0; i--) {
        Integer pos = offset + (i * 2)
        value = value.shiftLeft(8).add(new BigInteger(hex.substring(pos, pos + 2), 16))
    }
    return value.longValue()
}

String bytesToHex(List<Integer> bytes) {
    bytes.collect { String.format("%02x", it & 0xff) }.join()
}

String hexToIp(String hex) {
    if (!hex || hex.size() < 8) return ""
    return [0,2,4,6].collect { Integer.parseInt(hex.substring(it, it + 2), 16) }.join(".")
}
