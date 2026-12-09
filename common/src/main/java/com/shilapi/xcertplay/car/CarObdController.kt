package com.shilapi.xcertplay.car

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.obd.DtcReport
import com.shilapi.xcertplay.obd.EcuIdentification
import com.shilapi.xcertplay.obd.EcuIdentity
import com.shilapi.xcertplay.obd.ElmSession
import com.shilapi.xcertplay.obd.ElmSimulator
import com.shilapi.xcertplay.obd.ElmSimulatorServer
import com.shilapi.xcertplay.obd.ObdClient
import com.shilapi.xcertplay.obd.ObdDiagnostics
import com.shilapi.xcertplay.obd.ObdMonitor
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.ObdReading
import com.shilapi.xcertplay.obd.ObdSurvey
import com.shilapi.xcertplay.obd.ObdSurveyResult
import com.shilapi.xcertplay.obd.TcpObdLink
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the car's OBD adapter connected while the app runs: connect, first-contact survey once
 * per adapter, then live polling recorded to CSV, reconnecting with backoff when the link drops
 * or the engine computer doesn't answer (ignition off).
 *
 * All Compose state is written on the main thread; the link work runs on one worker thread.
 */
class CarObdController(context: Context, private val log: (String) -> Unit) {
    enum class Phase { OFF, CONNECTING, SURVEYING, LIVE, RETRYING }

    /** What [clearCodes] did. */
    enum class ClearResult {
        /** Mode 04 accepted; the codes were read again and went to [Observer.onDiagnostics]. */
        CLEARED,

        /** No live link to the engine computer. */
        NOT_LIVE,

        /** rpm is above 0, or was not read in the last few seconds: clearing needs ignition on, engine off. */
        ENGINE_RUNNING,

        /** The engine computer refused or the link broke. */
        FAILED,
    }

    /** Gets every reading and link event; called on the OBD worker threads, so it must be quick. */
    interface Observer {
        fun onReading(reading: ObdReading, atMillis: Long)
        fun onLinkDown(atMillis: Long)
        fun onSurvey(result: ObdSurveyResult, atMillis: Long)

        /** A full code read: at connect, when PID 01's lamp or count changes, on request and after a clear. */
        fun onDiagnostics(report: DtcReport, atMillis: Long) {}
    }

    @Volatile var observer: Observer? = null

    /** Latest vehicle speed in km/h and the [SystemClock.elapsedRealtime] it was read at. */
    @Volatile var latestSpeed: Pair<Double, Long>? = null
        private set

    /** Latest rpm and the [SystemClock.elapsedRealtime] it was read at. */
    @Volatile var latestRpm: Pair<Double, Long>? = null
        private set

    /**
     * The engine computer's identification (maker, part and software numbers), from the last
     * read; the full text is in [ecuIdentityFile]. Null until the first read.
     */
    var ecuIdentity by mutableStateOf<EcuIdentity?>(null)
        private set

    /** The last identification report as saved, kept across restarts; null when never read. */
    var ecuIdentityReport by mutableStateOf(runCatching { ecuIdentityFile(context).takeIf { it.isFile }?.readText() }.getOrNull())
        private set

    /** A code read or a clear is running, for a spinner on the Diagnóstico screen. */
    var diagnosticsBusy by mutableStateOf(false)
        private set

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val lock = Object()
    private val latest = ConcurrentHashMap<Int, ObdReading>()
    private val recorder = ObdCsvRecorder(recordingsDirectory(appContext), log)

    var phase by mutableStateOf(Phase.OFF)
        private set
    /** One line under the status: the protocol when live, the reason when retrying. */
    var detail by mutableStateOf<String?>(null)
        private set
    /** The current survey step while [Phase.SURVEYING]. */
    var progress by mutableStateOf<String?>(null)
        private set
    var survey by mutableStateOf<ObdSurveyResult?>(null)
        private set
    var live by mutableStateOf<List<ObdReading>>(emptyList())
        private set
    var adapter by mutableStateOf(AirPlayPersistence.loadObdAdapter(appContext))
        private set
    var autoConnect by mutableStateOf(AirPlayPersistence.loadObdAutoConnect(appContext))
        private set

    /**
     * Each connection loop owns one generation; [disconnect] and [select] start a new one, so a
     * loop still blocked in a Bluetooth connect can't keep running for the old adapter.
     */
    @Volatile private var generation = 0
    @Volatile private var activeLink: Closeable? = null
    @Volatile private var surveyRequested = false
    @Volatile private var linkError: String? = null
    private var livePosted = false
    private var lastSummaryMillis = 0L

    // The live client while [Phase.LIVE], for code reads beside the monitor (the session queues them).
    @Volatile private var liveClient: ObdClient? = null
    @Volatile private var liveSupported: Set<Int> = emptySet()
    @Volatile private var lastMonitorByte: Int? = null
    private val diagnosticsQueued = AtomicBoolean(false)
    private val diagnosticsWorker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "obd-diagnostics").apply { isDaemon = true }
    }

    /** Starts the connection loop when an adapter is chosen and auto-connect is on. */
    fun start() {
        if (adapter != null && autoConnect) connect()
    }

    fun connect() {
        val chosen = adapter ?: return
        val token = synchronized(lock) {
            if (looping) {
                lock.notifyAll()
                return
            }
            looping = true
            ++generation
        }
        Thread({ loop(chosen.first, token) }, "xcertplay-obd").apply { isDaemon = true; start() }
    }

    /** Stops the loop without waiting for it: closing the link unblocks whatever it was doing. */
    fun disconnect() {
        synchronized(lock) {
            generation++
            looping = false
            lock.notifyAll()
        }
        activeLink?.let { runCatching { it.close() } }
        liveClient = null
        latestSpeed = null
        latestRpm = null
        tellObserver { it.onLinkDown(System.currentTimeMillis()) }
        main.post { phase = Phase.OFF; detail = null; progress = null; live = emptyList() }
    }

    @Volatile private var looping = false

    /** Chooses an adapter: a Bluetooth address or an [ObdAdapterChoice] pseudo-address. */
    fun select(address: String, name: String) {
        disconnect()
        AirPlayPersistence.saveObdAdapter(appContext, address, name)
        adapter = address to name
        survey = null
        log("obd: adapter selected $name ($address)")
        connect()
    }

    fun forget() {
        disconnect()
        AirPlayPersistence.saveObdAdapter(appContext, null, null)
        AirPlayPersistence.saveObdSurveyedAddress(appContext, null)
        adapter = null
        survey = null
        live = emptyList()
    }

    fun changeAutoConnect(enabled: Boolean) {
        autoConnect = enabled
        AirPlayPersistence.saveObdAutoConnect(appContext, enabled)
    }

    /** Runs the survey again: now if connected, otherwise on the next connection. */
    fun requestSurvey() {
        surveyRequested = true
        if (looping) synchronized(lock) { lock.notifyAll() } else connect()
    }

    /**
     * Reads the engine computer's identification (read-only KWP requests, see [EcuIdentification])
     * when live and parked. Runs by itself once per app version; this asks for it again.
     */
    fun requestEcuIdentity() = scheduleEcuIdentity(auto = false)

    private fun scheduleEcuIdentity(auto: Boolean) {
        if (liveClient == null) return
        if (auto) {
            val previous = ecuIdentityReport
            if (previous != null && previous.lineSequence().any { it.startsWith("app=${appVersion()} ") }) return
        }
        runCatching { diagnosticsWorker.execute { readEcuIdentity(if (auto) "connect" else "requested") } }
    }

    /** On [diagnosticsWorker]. */
    private fun readEcuIdentity(reason: String) {
        val client = liveClient ?: return
        val speed = latestSpeed
        if (speed != null && SystemClock.elapsedRealtime() - speed.second <= RPM_FRESH_MILLIS && speed.first > 0.0) {
            log("obd: ecu id ($reason): skipped, the car is moving")
            return
        }
        main.post { diagnosticsBusy = true }
        try {
            log("obd: ecu id ($reason): reading the engine computer's identification (read-only)")
            val result = EcuIdentification.read(client, System.currentTimeMillis())
            val report = result.identity.report(appVersion())
            log("obd: ecu id report:\n$report")
            runCatching {
                val file = ecuIdentityFile(appContext)
                file.parentFile?.mkdirs()
                file.writeText(report)
            }.onFailure { log("obd: ecu id: not saved: $it") }
            main.post {
                ecuIdentity = result.identity
                ecuIdentityReport = report
            }
            if (result.restoreFailed) {
                // Polling would read with the wrong framing: reopen the link, which starts with ATZ.
                log("obd: ecu id: adapter not restored; reconnecting")
                activeLink?.let { runCatching { it.close() } }
            }
        } catch (e: IOException) {
            log("obd: ecu id ($reason): link lost: ${e.message}")
        } catch (e: RuntimeException) {
            log("obd: ecu id ($reason) failed: $e")
        } finally {
            main.post { diagnosticsBusy = false }
        }
    }

    private fun appVersion(): String = runCatching {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        @Suppress("DEPRECATION")
        "${info.versionName}(${info.versionCode})"
    }.getOrDefault("?")

    /** Reads the codes, readiness and freeze frame again, when live; the result goes to [Observer.onDiagnostics]. */
    fun requestDiagnostics() = scheduleDiagnostics("requested")

    /**
     * Mode 04: clears the stored codes, the freeze frame and the readiness monitors, then reads
     * the codes again. Refused unless the link is live and the engine is off with the ignition
     * on (rpm read as 0 in the last few seconds). [callback] runs on the main thread.
     */
    fun clearCodes(callback: (ClearResult) -> Unit) {
        val refusal = clearRefusal()
        if (refusal != null) {
            log("obd: clear codes refused: $refusal")
            main.post { callback(refusal) }
            return
        }
        diagnosticsWorker.execute {
            val result = clearNow()
            main.post { callback(result) }
        }
    }

    private fun clearRefusal(): ClearResult? {
        if (liveClient == null) return ClearResult.NOT_LIVE
        val rpm = latestRpm ?: return ClearResult.ENGINE_RUNNING
        val fresh = SystemClock.elapsedRealtime() - rpm.second <= RPM_FRESH_MILLIS
        return if (!fresh || rpm.first != 0.0) ClearResult.ENGINE_RUNNING else null
    }

    private fun clearNow(): ClearResult {
        // The engine may have started while this waited behind a read.
        clearRefusal()?.let { return it }
        val client = liveClient ?: return ClearResult.NOT_LIVE
        main.post { diagnosticsBusy = true }
        try {
            val cleared = try {
                client.clearDtcs()
            } catch (e: IOException) {
                log("obd: clear codes: link lost: ${e.message}")
                false
            }
            if (!cleared) return ClearResult.FAILED
            log("obd: codes cleared by the user")
            readDiagnostics("after clear")
            return ClearResult.CLEARED
        } finally {
            main.post { diagnosticsBusy = false }
        }
    }

    private fun scheduleDiagnostics(reason: String) {
        if (liveClient == null) return
        // One read waiting is enough: it will see whatever changed meanwhile.
        if (!diagnosticsQueued.compareAndSet(false, true)) return
        runCatching {
            diagnosticsWorker.execute {
                diagnosticsQueued.set(false)
                readDiagnostics(reason)
            }
        }.onFailure { diagnosticsQueued.set(false) }
    }

    /** On [diagnosticsWorker]. */
    private fun readDiagnostics(reason: String) {
        val client = liveClient ?: return
        main.post { diagnosticsBusy = true }
        try {
            val report = ObdDiagnostics.read(client, liveSupported, System.currentTimeMillis())
            if (report == null) {
                log("obd: diagnostics ($reason): Mode 03 unreadable")
                return
            }
            val frame = report.freezeFrame
            log(
                "obd: diagnostics ($reason): codes=[${report.codes.joinToString(" ") { "${it.code}${if (it.confirmed) "" else "(pending)"}" }}] " +
                    "mil=${report.milOn} count=${report.dtcCount} milKm=${report.distanceWithMilKm} " +
                    "ready=${report.monitorsComplete}/${report.monitors.size} " +
                    "freeze=${frame?.let { "${it.code} rpm=${it.rpm} speed=${it.speedKmh} coolant=${it.coolantC} load=${it.loadPercent}" } ?: "none"}",
            )
            tellObserver { it.onDiagnostics(report, report.readAtMillis) }
        } catch (e: IOException) {
            log("obd: diagnostics ($reason): link lost: ${e.message}")
        } catch (e: RuntimeException) {
            log("obd: diagnostics ($reason) failed: $e")
        } finally {
            main.post { diagnosticsBusy = false }
        }
    }

    fun close() {
        disconnect()
        recorder.close()
        diagnosticsWorker.shutdownNow()
        main.removeCallbacksAndMessages(null)
    }

    private fun current(token: Int) = token == generation

    private fun loop(address: String, token: Int) {
        var backoffMillis = FIRST_RETRY_MILLIS
        try {
            while (current(token)) {
                var monitor: ObdMonitor? = null
                var link: Closeable? = null
                var failed = false
                try {
                    setPhase(token, Phase.CONNECTING, null)
                    val session = openLink(address) { opening -> link = opening; activeLink = opening }
                    if (!current(token)) break
                    val client = ObdClient(session, log)
                    val init = client.initialize(AirPlayPersistence.loadObdProtocol(appContext))
                    if (!init.ok) throw IOException(init.error ?: "engine computer did not answer")
                    init.protocol?.number?.let { AirPlayPersistence.saveObdProtocol(appContext, it) }
                    val protocol = init.protocol?.description
                    backoffMillis = FIRST_RETRY_MILLIS
                    val supported = if (surveyRequested || AirPlayPersistence.loadObdSurveyedAddress(appContext) != address) {
                        setPhase(token, Phase.SURVEYING, protocol)
                        surveyRequested = false
                        val result = ObdSurvey(client, log) { step -> main.post { if (current(token)) progress = step } }.run()
                        if (!current(token)) break
                        if (result.ok) AirPlayPersistence.saveObdSurveyedAddress(appContext, address)
                        main.post { survey = result; progress = null }
                        tellObserver { it.onSurvey(result, System.currentTimeMillis()) }
                        // Going "live" on a failed survey would show only the battery and hide
                        // the real problem; let the retry loop surface the error instead.
                        if (!result.ok) throw IOException(result.error ?: "survey failed")
                        result.supported
                    } else {
                        client.supportedPids()
                    }
                    if (!current(token)) break
                    setPhase(token, Phase.LIVE, protocol)
                    recorder.start(protocol)
                    linkError = null
                    monitor = ObdMonitor(client, supported, ::onReading) { error ->
                        linkError = error
                        synchronized(lock) { lock.notifyAll() }
                    }.also { it.start() }
                    liveSupported = supported
                    lastMonitorByte = null
                    liveClient = client
                    scheduleDiagnostics("connect")
                    scheduleEcuIdentity(auto = true)
                    synchronized(lock) {
                        while (current(token) && linkError == null && !surveyRequested) lock.wait(SUMMARY_PERIOD_MILLIS)
                    }
                    linkError?.let { throw IOException(it) }
                } catch (_: InterruptedException) {
                    break
                } catch (error: Exception) {
                    if (!current(token)) break
                    log("obd: connection ended: ${error.message}; retrying in ${backoffMillis / 1000} s")
                    setPhase(token, Phase.RETRYING, error.message)
                    tellObserver { it.onLinkDown(System.currentTimeMillis()) }
                    failed = true
                } finally {
                    liveClient = null
                    monitor?.stop()
                    recorder.close()
                    link?.let { runCatching { it.close() } }
                    if (activeLink === link) activeLink = null
                }
                if (failed) {
                    synchronized(lock) {
                        if (current(token) && !surveyRequested) lock.wait(backoffMillis)
                    }
                    backoffMillis = (backoffMillis * 2).coerceAtMost(MAX_RETRY_MILLIS)
                }
            }
        } catch (_: InterruptedException) {
            // Shutting down.
        } finally {
            synchronized(lock) { if (current(token)) looping = false }
        }
    }

    /**
     * Opens the chosen link. The link is handed to [publish] before its blocking open, so
     * [disconnect] can abort a slow Bluetooth connect by closing it.
     */
    private fun openLink(address: String, publish: (Closeable) -> Unit): ElmSession = when (val choice = ObdAdapterChoice.parse(address)) {
        is ObdAdapterChoice.Simulator -> {
            val server = ElmSimulatorServer(choice.profile, port = 0).start()
            val tcp = TcpObdLink("127.0.0.1", server.port)
            publish(Closeable { tcp.close(); server.close() })
            tcp.open()
        }
        is ObdAdapterChoice.Tcp -> {
            val tcp = TcpObdLink(choice.host, choice.port)
            publish(tcp)
            tcp.open()
        }
        is ObdAdapterChoice.Bluetooth -> {
            val bluetooth = ObdAdapterFinder(appContext, log).adapter
                ?: throw IOException("this unit has no Bluetooth")
            if (!bluetooth.isEnabled) throw IOException("Bluetooth is off")
            val link = BluetoothObdLink(bluetooth, choice.address, log)
            publish(link)
            link.open()
        }
    }

    private fun onReading(reading: ObdReading) {
        latest[reading.pid] = reading
        recorder.record(reading)
        val now = SystemClock.elapsedRealtime()
        if (reading.pid == SPEED_PID) reading.value?.let { latestSpeed = it to now }
        if (reading.pid == RPM_PID) reading.value?.let { latestRpm = it to now }
        if (reading.pid == MONITOR_STATUS_PID && reading.raw.isNotEmpty()) {
            // Byte A is the lamp and the code count: a change means codes came or went.
            val previous = lastMonitorByte
            lastMonitorByte = reading.raw[0]
            if (previous != null && previous != reading.raw[0]) scheduleDiagnostics("PID 01 changed %02X -> %02X".format(previous, reading.raw[0]))
        }
        tellObserver { it.onReading(reading, System.currentTimeMillis()) }
        if (now - lastSummaryMillis >= SUMMARY_PERIOD_MILLIS) {
            lastSummaryMillis = now
            log("obd: live ${summary()}")
        }
        synchronized(latest) {
            if (livePosted) return
            livePosted = true
        }
        main.postDelayed({
            synchronized(latest) { livePosted = false }
            live = latest.values.sortedBy { LIVE_ORDER.indexOf(it.pid).let { index -> if (index < 0) 1000 + it.pid else index } }
        }, LIVE_REFRESH_MILLIS)
    }

    @Volatile private var observerFailures = 0
    @Volatile private var lastObserverFailureLog = -60_000L

    private inline fun tellObserver(event: (Observer) -> Unit) {
        val target = observer ?: return
        try {
            event(target)
        } catch (e: Throwable) {
            // Trip and alert bookkeeping must never take the OBD link, or the app and CarPlay
            // with it, down: an Error on the monitor thread would kill the process.
            // At most a line a minute: a persistent bug would otherwise log every reading.
            val now = SystemClock.elapsedRealtime()
            observerFailures++
            if (now - lastObserverFailureLog >= 60_000L) {
                lastObserverFailureLog = now
                log("obd: observer failed ($observerFailures so far): $e")
            }
        }
    }

    private fun summary(): String = LIVE_ORDER.mapNotNull { pid ->
        latest[pid]?.let { reading ->
            val name = if (pid < 0) "battery" else ObdPids.get(pid)?.nameEn ?: "%02X".format(pid)
            "$name=${reading.value?.let { "%.1f".format(java.util.Locale.US, it) } ?: "?"}"
        }
    }.joinToString(" ")

    private fun setPhase(token: Int, value: Phase, info: String?) {
        if (value != Phase.LIVE) {
            latest.clear()
            latestSpeed = null
            latestRpm = null
        }
        main.post {
            if (!current(token)) return@post
            phase = value
            detail = info
            if (value != Phase.SURVEYING) progress = null
            if (value == Phase.RETRYING) live = emptyList()
        }
    }

    companion object {
        private const val FIRST_RETRY_MILLIS = 10_000L
        private const val MAX_RETRY_MILLIS = 60_000L
        private const val SUMMARY_PERIOD_MILLIS = 60_000L
        private const val LIVE_REFRESH_MILLIS = 500L
        private const val SPEED_PID = 0x0D
        private const val RPM_PID = 0x0C
        private const val MONITOR_STATUS_PID = 0x01

        /** With the engine off the monitor asks rpm every 2 s. */
        private const val RPM_FRESH_MILLIS = 6_000L

        /** Display and summary order: what a driver cares about first; -1 is the battery voltage. */
        private val LIVE_ORDER = listOf(0x05, -1, 0x0C, 0x0D, 0x04, 0x0B, 0x11, 0x0F, 0x0E, 0x06, 0x07, 0x2F, 0x33, 0x46, 0x01)

        /** The engine computer's identification report; also copied to the stick's backup folder. */
        fun ecuIdentityFile(context: Context): File = File(context.applicationContext.filesDir, "central-do-motor.txt")

        fun recordingsDirectory(context: Context): File =
            File(context.getExternalFilesDir(null) ?: context.filesDir, "obd")
    }
}

/** What an adapter setting points at: a Bluetooth adapter, a Wi-Fi (TCP) adapter, or the simulator. */
sealed interface ObdAdapterChoice {
    data class Bluetooth(val address: String) : ObdAdapterChoice
    data class Tcp(val host: String, val port: Int) : ObdAdapterChoice
    data class Simulator(val profile: ElmSimulator.Profile) : ObdAdapterChoice

    companion object {
        const val SIMULATOR_PREFIX = "sim:"
        const val TCP_PREFIX = "tcp:"

        fun parse(address: String): ObdAdapterChoice = when {
            address.startsWith(SIMULATOR_PREFIX) -> Simulator(
                ElmSimulator.Profile.entries.firstOrNull { it.name.equals(address.removePrefix(SIMULATOR_PREFIX), ignoreCase = true) }
                    ?: ElmSimulator.Profile.C3_KWP,
            )
            address.startsWith(TCP_PREFIX) -> {
                val hostPort = address.removePrefix(TCP_PREFIX)
                Tcp(hostPort.substringBeforeLast(':'), hostPort.substringAfterLast(':').toIntOrNull() ?: 35000)
            }
            else -> Bluetooth(address)
        }
    }
}
