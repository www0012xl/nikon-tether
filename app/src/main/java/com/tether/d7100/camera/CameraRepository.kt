package com.tether.d7100.camera

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import com.tether.d7100.BuildConfig
import com.tether.d7100.ptp.Ptp
import com.tether.d7100.ptp.PtpDeviceInfo
import com.tether.d7100.ptp.PtpException
import com.tether.d7100.ptp.PtpIoException
import com.tether.d7100.ptp.PtpPacket
import com.tether.d7100.ptp.PtpPropDesc
import com.tether.d7100.ptp.PtpReader
import com.tether.d7100.ptp.PtpSession
import com.tether.d7100.ptp.PtpStorageInfo
import com.tether.d7100.ptp.PtpUsbTransport
import com.tether.d7100.util.ExifLite
import com.tether.d7100.util.FilterSpec
import com.tether.d7100.util.Fmt
import com.tether.d7100.util.GlDiag
import com.tether.d7100.util.PhotoDates
import com.tether.d7100.util.LiveViewFrames
import com.tether.d7100.util.PhotoFilters
import com.tether.d7100.util.RawPreview
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.cos
import kotlin.math.sin

private class TransferAbortedException : Exception("aborted")

/**
 * Single owner of the USB / PTP session. All UI state is exposed as [StateFlow]s.
 */
class CameraRepository(context: Context) {

    private val appContext: Context = context.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val prefs = appContext.getSharedPreferences("tether", Context.MODE_PRIVATE)
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ------------------------------------------------------------------ observable state

    private val _device = MutableStateFlow<UsbDevice?>(null)
    val device: StateFlow<UsbDevice?> = _device

    private val _hasPermission = MutableStateFlow(false)
    val hasPermission: StateFlow<Boolean> = _hasPermission

    private val _connection = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connection: StateFlow<ConnectionState> = _connection

    private val _lens = MutableStateFlow(LensState())
    val lens: StateFlow<LensState> = _lens

    private val _objects = MutableStateFlow<List<CameraObject>>(emptyList())
    val objects: StateFlow<List<CameraObject>> = _objects

    private val _catalog = MutableStateFlow<CatalogState>(CatalogState.Idle)
    val catalog: StateFlow<CatalogState> = _catalog

    private val _transfers = MutableStateFlow<List<TransferItem>>(emptyList())
    val transfers: StateFlow<List<TransferItem>> = _transfers

    private val _capture = MutableStateFlow<CaptureState>(CaptureState.Idle)
    val capture: StateFlow<CaptureState> = _capture

    private val _autoSave = MutableStateFlow(prefs.getBoolean("auto_save", true))
    val autoSave: StateFlow<Boolean> = _autoSave

    /** Format used as the primary row in the batch-save sheet; remembered across sessions. */
    private val _saveMode = MutableStateFlow(SaveMode.fromKey(prefs.getString(KEY_SAVE_MODE, null)))
    val saveMode: StateFlow<SaveMode> = _saveMode

    fun setSaveMode(mode: SaveMode) {
        _saveMode.value = mode
        prefs.edit().putString(KEY_SAVE_MODE, mode.name).apply()
    }

    /** Lifetime count / size of files successfully saved into the phone gallery. */
    private val _savedTotals = MutableStateFlow(
        SavedTotals(prefs.getInt(KEY_SAVED_FILES, 0), prefs.getLong(KEY_SAVED_BYTES, 0L))
    )
    val savedTotals: StateFlow<SavedTotals> = _savedTotals

    private fun recordSaved(bytes: Long) {
        val cur = _savedTotals.value
        val next = SavedTotals(cur.files + 1, cur.bytes + bytes.coerceAtLeast(0L))
        _savedTotals.value = next
        prefs.edit().putInt(KEY_SAVED_FILES, next.files).putLong(KEY_SAVED_BYTES, next.bytes).apply()
    }

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs

    private val _storage = MutableStateFlow<PtpStorageInfo?>(null)
    val storage: StateFlow<PtpStorageInfo?> = _storage

    private val _deviceInfo = MutableStateFlow<PtpDeviceInfo?>(null)
    val deviceInfo: StateFlow<PtpDeviceInfo?> = _deviceInfo

    // ------------------------------------------------------------------ internals

    @Volatile private var transport: PtpUsbTransport? = null
    @Volatile private var session: PtpSession? = null
    @Volatile private var storageId: Int = 0
    @Volatile private var propDescriptorsLoaded = false
    @Volatile private var manualDisconnect = false
    /** elapsedRealtime of the latest USB attach (used to let the camera settle before the first command). */
    @Volatile private var deviceSeenAt = 0L
    @Volatile private var transferRunning = false
    @Volatile private var previewRunning = false
    @Volatile private var captureBusy = false
    @Volatile private var cancelCurrent = false
    @Volatile private var demoMode = false
    /** True only while the camera home tab is composed and the app is in the foreground. */
    @Volatile private var homePollActive = false
    private var demoHandleSeq = 500
    private var demoLensIndex = 0

    // mounted-lens tracking (inferred from live focal length / aperture)
    @Volatile private var lensSpec: LensSpec? = null
    /** Lens implied by the mounted lens' aperture range (from the FNumber descriptor). */
    @Volatile private var lensApertureHint: LensSpec? = null
    @Volatile private var lensGen = 0
    private var lensViolations = 0
    private var lensObsMin = Double.MAX_VALUE
    private var lensObsMax = 0.0

    private val heavyIo: Boolean get() = transferRunning || previewRunning
    private val propTypes = ConcurrentHashMap<Int, Int>()
    private val connectMutex = Mutex()

    private val transferLock = Any()
    private val logLock = Any()
    private val transferSignal = Channel<Unit>(Channel.CONFLATED)

    @Volatile private var pendingPermission: CompletableDeferred<Boolean>? = null
    private var receiversRegistered = false

    // ------------------------------------------------------------------ USB plumbing

    private fun registerReceivers() {
        if (receiversRegistered) return
        receiversRegistered = true
        val attachFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(appContext, object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                refreshDevice()
            }
        }, attachFilter, ContextCompat.RECEIVER_NOT_EXPORTED)

        val permFilter = IntentFilter(ACTION_USB_PERMISSION)
        ContextCompat.registerReceiver(appContext, object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val d = _device.value ?: findCamera()
                val granted = d != null && usbManager.hasPermission(d)
                _hasPermission.value = granted
                pendingPermission?.complete(granted)
            }
        }, permFilter, ContextCompat.RECEIVER_EXPORTED)
    }

    private fun findCamera(): UsbDevice? {
        val list = usbManager.deviceList.values
        return list.firstOrNull { it.vendorId == Ptp.NIKON_VENDOR_ID }
            ?: list.firstOrNull { d ->
                (0 until d.interfaceCount).any {
                    runCatching { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE }.getOrDefault(false)
                }
            }
    }

    /** Safe to call from any thread: device probing and teardown happen on the IO dispatcher. */
    fun refreshDevice() {
        appScope.launch { refreshDeviceInternal() }
    }

    private fun refreshDeviceInternal() {
        if (demoMode) return
        val d = findCamera()
        val prev = _device.value
        if (d == null) {
            if (prev != null || session != null || _connection.value !is ConnectionState.Disconnected) {
                handleLost("相机已断开连接")
            }
            _device.value = null
            _hasPermission.value = false
            deviceSeenAt = 0L
            return
        }
        if (prev != null && prev.deviceId != d.deviceId) {
            handleLost("检测到新的 USB 设备")
        }
        if (prev == null || prev.deviceId != d.deviceId) {
            log("检测到 USB 设备 VID=%04X PID=%04X".format(d.vendorId, d.productId))
            deviceSeenAt = SystemClock.elapsedRealtime()
        }
        _device.value = d
        _hasPermission.value = usbManager.hasPermission(d)
        autoConnectIfPossible(d)
    }

    private fun autoConnectIfPossible(d: UsbDevice) {
        if (manualDisconnect) return
        val c = _connection.value
        if (c is ConnectionState.Connected || c is ConnectionState.Connecting || c is ConnectionState.Failed) return
        if (usbManager.hasPermission(d)) {
            appScope.launch { connectInternal(d, silent = true) }
        }
    }

    /** Called from the UI "连接相机" button. */
    fun connect() {
        manualDisconnect = false
        val d = _device.value ?: findCamera()
        if (d == null) {
            refreshDevice()
            return
        }
        _device.value = d
        appScope.launch { connectInternal(d, silent = false) }
    }

    fun disconnect() {
        manualDisconnect = true
        demoMode = false
        stopLiveView()
        _recording.value = RecordingState()
        appScope.launch {
            cleanupPtp()
            _connection.value = ConnectionState.Disconnected
            _lens.value = LensState()
            resetLensTracking()
            _objects.value = emptyList()
            resetCatalogPaging()
            _catalog.value = CatalogState.Idle
            _capture.value = CaptureState.Idle
            _storage.value = null
            _deviceInfo.value = null
            _cameraSettings.value = emptyList()
            settingDescs.clear()
            thumbPending.values.forEach { it.complete(null) }
            failActiveTransfers("已断开连接")
            log("已断开 PTP 会话")
        }
    }

    private fun handleLost(reason: String) {
        log(reason)
        stopLiveView()
        _recording.value = RecordingState()
        cleanupPtp()
        _connection.value = ConnectionState.Disconnected
        _lens.value = LensState()
        resetLensTracking()
        _objects.value = emptyList()
        resetCatalogPaging()
        _catalog.value = CatalogState.Idle
        _capture.value = CaptureState.Idle
        _storage.value = null
        _deviceInfo.value = null
        _cameraSettings.value = emptyList()
        settingDescs.clear()
        manualDisconnect = false
        thumbPending.values.forEach { it.complete(null) }
        failActiveTransfers(reason)
    }

    private suspend fun requestPermission(d: UsbDevice): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        pendingPermission = deferred
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getBroadcast(
            appContext, 0,
            Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName),
            flags
        )
        usbManager.requestPermission(d, pi)
        val ok = withTimeoutOrNull(90_000) { deferred.await() } ?: false
        pendingPermission = null
        return ok || usbManager.hasPermission(d)
    }

    private suspend fun connectInternal(d: UsbDevice, silent: Boolean) {
        connectMutex.withLock {
            val c = _connection.value
            if (c is ConnectionState.Connected || c is ConnectionState.Connecting) return
            if (silent && c is ConnectionState.Failed) return

            _connection.value = ConnectionState.Connecting("正在请求 USB 访问权限…")
            if (!usbManager.hasPermission(d)) {
                val granted = requestPermission(d)
                _hasPermission.value = usbManager.hasPermission(d)
                if (!granted) {
                    _connection.value = ConnectionState.Failed("未获得 USB 访问权限，请重新连接并允许访问")
                    return
                }
            }
            // A camera needs a moment after enumeration before it answers PTP: give it at least
            // 1.5 s since attach so the very first command is not written while the camera NAKs.
            val seen = deviceSeenAt
            if (seen > 0L) {
                val remain = 1500L - (SystemClock.elapsedRealtime() - seen)
                if (remain > 0) {
                    log("等待相机 USB 初始化（${remain} ms）…")
                    delay(remain)
                }
            }
            _connection.value = ConnectionState.Connecting("正在建立 PTP 会话…")
            try {
                val connected = withContext(Dispatchers.IO) { openPtp(d) }
                _connection.value = connected
                log("连接成功：${connected.model}")
                launchCatalog()
            } catch (e: Throwable) {
                log("连接失败：${e.message}")
                cleanupPtp()
                _connection.value = ConnectionState.Failed(e.message ?: "连接失败")
            }
        }
    }

    /**
     * Opens the PTP session. The first attempt is kept minimal on purpose: openDevice ->
     * claimInterface -> write -> read with nothing in between (a SET_INTERFACE here makes real
     * Nikon bodies stop answering on PTP). If that fails, up to two more attempts reuse a fresh
     * transport in recovery mode: the camera may still hold an unread response from the aborted
     * transaction (it then NAKs every new write), so endpoint halt is cleared and stale IN data is
     * swallowed first. The third attempt also tries GetDeviceInfo before OpenSession for bodies
     * that only answer outside a session. Every step and its duration is logged.
     */
    private fun openPtp(d: UsbDevice): ConnectionState.Connected {
        log("连接流程 v8：OpenSession txId=0；IN 读取 16KB 大缓冲+残留缓存，立即失败自动清 halt 重试")
        var lastError: Throwable? = null
        for (attempt in 1..3) {
            val t = PtpUsbTransport(usbManager, d)
            val t0 = SystemClock.elapsedRealtime()
            var s: PtpSession? = null
            try {
                t.open(recover = attempt > 1)
                log("USB 已打开（第 $attempt/3 次${if (attempt > 1) "，已清端点堵塞/残留数据" else ""}）：${t.summary}")
                s = PtpSession(t)
                if (attempt == 3) {
                    // bodies that only answer GetDeviceInfo before a session exists
                    val pre = s.getDeviceInfo()
                    log("会话前 GetDeviceInfo：${pre.manufacturer} ${pre.model} 固件 ${pre.deviceVersion}")
                    s.openSession()
                } else {
                    s.openSession()
                }
                val info = s.getDeviceInfo()
                log("相机：${info.manufacturer} ${info.model} 固件 ${info.deviceVersion} 序列号 ${info.serialNumber.ifBlank { "-" }}")
                log("PTP 操作数 ${info.operations.size}，设备属性数 ${info.properties.size}")
                val ids = s.getStorageIds()
                storageId = ids.firstOrNull() ?: 0
                _storage.value = if (storageId != 0) runCatching { s.getStorageInfo(storageId) }.getOrNull() else null
                _deviceInfo.value = info
                transport = t
                session = s
                propTypes.clear()
                propDescriptorsLoaded = false
                resetLensTracking()
                mountCachedLensOnConnect()
                _objects.value = emptyList()
                _catalog.value = CatalogState.Idle
                thumbMemory.evictAll()
                quickMemory.evictAll()
                fullMemory.evictAll()
                thumbFailed.clear()
                loadPropDescriptors(s)
                appScope.launch { loadCameraSettingsInternal() }
                // Diagnostic only: standard PTP has no external-flash brand/model property, so
                // sweep the Nikon vendor property space once per connection to see what the body
                // actually exposes (results in logcat tag "Tether" and filesDir/vendor_probe.txt).
                val probeSession = s
                if (probeSession != null) {
                    appScope.launch {
                        delay(2500)
                        probeVendorProperties(probeSession)
                    }
                }
                return ConnectionState.Connected(
                    model = info.model.ifBlank { "Nikon D7100" },
                    manufacturer = info.manufacturer,
                    serial = info.serialNumber
                )
            } catch (e: Throwable) {
                lastError = e
                log("连接尝试 $attempt/3 失败（${SystemClock.elapsedRealtime() - t0} ms）：${e.message}")
                // only close a session that actually opened; otherwise skip straight to recovery
                if (s?.sessionOpen == true) runCatching { s.closeSession() }
                cleanupAttempt(t)
                if (attempt < 3) {
                    log("清除端点堵塞并重新打开 USB 后重试…")
                    Thread.sleep(350L * attempt)
                }
            }
        }
        throw lastError ?: PtpIoException("连接失败")
    }

    /** Tears down a failed transport and swallows a late response so the next attempt can write. */
    private fun cleanupAttempt(t: PtpUsbTransport) {
        runCatching { t.resetEndpoints() }
        runCatching { t.drainInput(120) }
        runCatching { t.close() }
    }

    private fun cleanupPtp() {
        val s = session
        val t = transport
        session = null
        transport = null
        runCatching { s?.closeSession() }
        runCatching { t?.close() }
        propTypes.clear()
        propDescriptorsLoaded = false
    }

    // ------------------------------------------------------------------ lens / live parameters

    private fun loadPropDescriptors(s: PtpSession) {
        lensApertureHint = null
        for (code in LENS_PROPS) {
            val payload = runCatching { s.getDevicePropDescPayload(code) }.getOrNull()
            val desc = payload?.let { runCatching { PtpSession.parsePropDesc(it) }.getOrNull() }
            if (desc == null) {
                log("属性 0x%04X 描述符不可用".format(code))
                continue
            }
            propTypes[code] = desc.dataType
            val hex = payload.take(36).joinToString(" ") { "%02X".format(it) }
            log(
                "属性 0x%04X 可用 类型=0x%04X getSet=%d 当前=%s form=%d 选项=%d 原始=[%s]"
                    .format(code, desc.dataType, desc.getSet, desc.currentValue.toString(),
                        desc.formFlag, desc.enumValues?.size ?: 0, hex)
            )
            if (code == Ptp.PROP_FNUMBER) {
                // the aperture descriptor lists what the mounted lens can do: fastest aperture
                // f/1.8 means the 50 mm prime, f/3.5+ the 18-140 zoom — tells them apart even
                // while shooting at f/5 where focal/aperture alone are ambiguous
                val nums = desc.enumValues?.mapNotNull { (it as? Number)?.toDouble() }?.filter { it > 0.0 }
                val mn = nums?.minOrNull() ?: (desc.minValue as? Number)?.toDouble()?.takeIf { it > 0.0 }
                if (mn != null) {
                    val apMin = mn / 100.0
                    val hint = when {
                        apMin <= 2.8 -> LensCatalog.prime
                        apMin >= 3.0 -> LensCatalog.zoom
                        else -> null
                    }
                    lensApertureHint = hint
                    log(
                        "光圈描述符：最小 f/%.2f 选项=%d → 镜头判定=%s".format(
                            apMin, desc.enumValues?.size ?: 0, hint?.name ?: "不确定"
                        )
                    )
                }
            }
        }
        // FlashMode (0x500C) is sometimes missing from the descriptor table even though a plain
        // GetDevicePropValue answers: probe it directly with the standard UINT16 type
        if (!propTypes.containsKey(Ptp.PROP_FLASH_MODE)) {
            val direct = runCatching { s.getDevicePropValue(Ptp.PROP_FLASH_MODE, Ptp.DT_UINT16) }.getOrNull()
            if (direct is Number) {
                propTypes[Ptp.PROP_FLASH_MODE] = Ptp.DT_UINT16
                log("属性 0x500C 描述符不可用，直接读取成功：值=0x%04X".format(direct.toInt()))
            } else {
                log("属性 0x500C 闪光模式读取失败（描述符和直接读取都无响应）")
            }
        }
        propDescriptorsLoaded = true
        _lens.value = _lens.value.copy(supportedProps = propTypes.keys.toSet())
    }

    private suspend fun lensPollLoop() {
        while (true) {
            delay(700)
            // Only poll while the camera home is actually on screen in the foreground: no PTP
            // traffic while browsing the gallery, viewing live view, or when the app is hidden.
            if (!homePollActive) continue
            val s = session ?: continue
            if (_connection.value !is ConnectionState.Connected) continue
            if (!propDescriptorsLoaded) continue
            if (propTypes.isEmpty()) continue
            // live view owns the PTP session almost continuously; polling here would steal
            // frame slots and make the finder stutter
            if (heavyIo || captureBusy || liveViewActive) continue
            try {
                _lens.value = applyLensTracking(pollLens(s))
            } catch (e: Exception) {
                // A single failure is normal while the camera is busy writing a file; only log.
                log("读取相机状态失败：${e.message}")
                val d = _device.value
                if (d != null && usbManager.deviceList.values.none { it.deviceId == d.deviceId }) {
                    refreshDevice()
                }
            }
        }
    }

    private var pollRound = 0

    /**
     * Diagnostic sweep of Nikon vendor property codes (0xD000..0xD1FF) run once after each
     * connection. Standard PTP has no external-flash brand/model property, so this records every
     * vendor property the body answers to: code, type, writable flag, current value, and its
     * enumeration or range. Written to logcat (tag "Tether") and `filesDir/vendor_probe.txt`
     * (pull with `adb shell run-as com.tether.d7100 cat files/vendor_probe.txt`). Runs in the
     * background, yields during capture / transfer / live view and stops when the session ends.
     */
    private suspend fun probeVendorProperties(s: PtpSession) {
        if (demoMode || session !== s) return
        val found = ArrayList<String>()
        var probed = 0
        var slowStreak = 0
        var aborted = false
        for (code in 0xD000..0xD1FF) {
            if (session !== s || _connection.value !is ConnectionState.Connected) return
            while (heavyIo || captureBusy || liveViewActive) {
                delay(300)
                if (session !== s || _connection.value !is ConnectionState.Connected) return
            }
            val t0 = SystemClock.elapsedRealtime()
            // single shot with a short timeout: an unsupported code must not eat the default 5 s
            val desc = runCatching { s.getDevicePropDesc(code, timeoutMs = 400, singleShot = true) }.getOrNull()
            probed++
            val dt = SystemClock.elapsedRealtime() - t0
            if (dt >= 350) slowStreak++ else slowStreak = 0
            if (desc != null && desc.dataType != 0) {
                val extra = when {
                    desc.enumValues != null -> " enum=" + desc.enumValues.take(12).joinToString(",")
                    desc.minValue != null -> " range=${desc.minValue}..${desc.maxValue} step ${desc.stepValue}"
                    else -> ""
                }
                val line = "0x%04X type=0x%04X %s cur=%s%s".format(
                    code, desc.dataType, if (desc.writable) "rw" else "ro", desc.currentValue, extra
                )
                found.add(line)
                Log.i(TAG, "vendor prop $line")
            }
            if (probed % 16 == 0) delay(40)
            if (slowStreak >= 6) {
                // the body keeps timing out on unknown codes: stop instead of stalling USB
                aborted = true
                break
            }
        }
        val report = buildString {
            appendLine("Nikon vendor property probe: scanned $probed codes, ${found.size} answered" + if (aborted) " (aborted after 6 consecutive timeouts)" else "")
            found.forEach { appendLine(it) }
        }
        runCatching { File(appContext.filesDir, "vendor_probe.txt").writeText(report) }
        log("私有属性探测完成：扫描 $probed 个，机身应答 ${found.size} 个" + if (aborted) "（连续超时已中止）" else "" + "（详见 vendor_probe.txt / logcat）")
        found.take(20).forEach { log("私有属性 $it") }
    }

    private fun pollLens(s: PtpSession): LensState {
        var st = _lens.value
        val polled = HashMap<Int, Any>()
        // Metering / focus mode change rarely: read them only every 5th round (~3.5 s) to keep
        // the 700 ms poll nearly as cheap as before.
        val readSlow = pollRound % 5 == 0
        pollRound++
        for ((code, type) in propTypes) {
            if (!readSlow && (code == Ptp.PROP_METERING_MODE || code == Ptp.PROP_FOCUS_MODE)) continue
            val v = runCatching { s.getDevicePropValue(code, type) }.getOrNull() ?: continue
            val num = v as? Number
            if (num != null) polled[code] = num
            st = when (code) {
                // D7100 reports 0x5008 in 0.01 mm units (18 mm -> 1800); internal unit is mm
                Ptp.PROP_FOCAL_LENGTH -> st.copy(focalLengthMm = num?.toDouble()?.div(100.0))
                Ptp.PROP_FNUMBER -> st.copy(fNumber = num?.toDouble()?.div(100.0))
                Ptp.PROP_EXPOSURE_TIME -> st.copy(exposureTimeSec = num?.toDouble()?.div(10000.0))
                Ptp.PROP_EXPOSURE_INDEX -> st.copy(iso = num?.toInt())
                Ptp.PROP_EXPOSURE_BIAS -> st.copy(exposureBiasEv = num?.toDouble()?.div(1000.0))
                Ptp.PROP_EXPOSURE_PROGRAM -> st.copy(exposureProgram = num?.toInt())
                Ptp.PROP_BATTERY_LEVEL -> st.copy(battery = num?.toInt())
                Ptp.PROP_FLASH_MODE -> st.copy(flashMode = num?.toInt())
                else -> st
            }
        }
        // The body-settings list shares the same round-trips: refresh its values in place, and
        // only emit a new list when something actually changed (no extra PTP traffic).
        if (polled.isNotEmpty()) syncSettingValues(polled)
        return st
    }

    private fun syncSettingValues(polled: Map<Int, Any>) {
        val cur = _cameraSettings.value
        if (cur.isEmpty()) return
        var changed = false
        val next = cur.map { st ->
            val v = polled[st.code] ?: return@map st
            val def = SETTING_DEFS.firstOrNull { it.code == st.code } ?: return@map st
            if (sameNumber(st.rawValue, v)) return@map st
            changed = true
            st.copy(
                valueText = formatSettingValue(def.format, v),
                rawValue = v,
                options = st.options.map { it.copy(selected = sameNumber(it.value, v)) }
            )
        }
        if (changed) _cameraSettings.value = next
    }

    // ------------------------------------------------------------------ camera settings (PTP properties)

    private val _cameraSettings = MutableStateFlow<List<CameraSetting>>(emptyList())
    val cameraSettings: StateFlow<List<CameraSetting>> = _cameraSettings

    private val settingDescs = ConcurrentHashMap<Int, PtpPropDesc>()
    private var demoSettings: List<CameraSetting> = emptyList()

    /** Reads the standard PTP body settings the camera advertises, including allowed values. */
    private fun loadCameraSettingsInternal(retries: Int = 3) {
        if (demoMode) {
            _cameraSettings.value = demoSettings
            return
        }
        val s = session ?: return
        if (_connection.value !is ConnectionState.Connected) return
        settingDescs.clear()
        val out = ArrayList<CameraSetting>()
        for (def in SETTING_DEFS) {
            // Ask for the descriptor directly instead of trusting DeviceInfo.properties: Nikon
            // bodies often omit standard properties there while answering GetDevicePropDesc fine.
            val r = runCatching { s.getDevicePropDesc(def.code) }
            val desc = r.getOrNull()
            if (desc == null) {
                log("机身设置：${def.label} (0x%04X) 描述符读取失败：${r.exceptionOrNull()?.message ?: "无响应"}".format(def.code))
                continue
            }
            if (desc.dataType == 0) {
                log("机身设置：${def.label} (0x%04X) 描述符 dataType=0".format(def.code))
                continue
            }
            settingDescs[def.code] = desc
            out.add(desc.toSetting(def))
        }
        _cameraSettings.value = out
        log("机身设置：读取到 ${out.size} 项：" + out.joinToString("，") {
            "${it.label}=${it.valueText}${if (settingDescs[it.code]?.writable == true) "[rw]" else "[ro]"}(${it.options.size}档)"
        })
        if (out.isEmpty() && retries > 0 && _connection.value is ConnectionState.Connected && session === s) {
            // the session is usually busy right after connecting (catalog pass): try again shortly
            appScope.launch {
                delay(700)
                if (session === s) loadCameraSettingsInternal(retries - 1)
            }
        }
    }

    fun refreshCameraSettings() {
        appScope.launch {
            if (heavyIo) waitForHeavyIo()
            loadCameraSettingsInternal()
        }
    }

    /**
     * Gates the 700 ms lens/settings poll to when the camera home is on screen in the foreground,
     * so there is no USB traffic while browsing the gallery, filming in live view, or in the
     * background. The body-settings values ride on the same round-trips as the lens parameters.
     */
    fun setHomePollActive(active: Boolean) {
        homePollActive = active
    }

    /**
     * Writes one enumerated setting (SetDevicePropValue) and re-reads it to confirm. Failures are
     * translated into short human messages; raw PTP response names never reach the UI verbatim
     * except through [Ptp.responseName]'s Chinese mapping.
     */
    suspend fun applyCameraSetting(code: Int, newValue: Any?): Result<String> = withContext(Dispatchers.IO) {
        val def = SETTING_DEFS.firstOrNull { it.code == code }
            ?: return@withContext Result.failure(Exception("未知设置"))
        if (demoMode) {
            val optLabel = demoSettings.firstOrNull { it.code == code }
                ?.options?.firstOrNull { it.value == newValue }?.label
                ?: formatSettingValue(def.format, newValue)
            demoSettings = demoSettings.map { st ->
                if (st.code != code) st else st.copy(
                    valueText = optLabel,
                    rawValue = newValue,
                    options = st.options.map { it.copy(selected = it.value == newValue) }
                )
            }
            applySettingToLens(code, newValue)
            _cameraSettings.value = demoSettings
            return@withContext Result.success(optLabel)
        }
        val desc = settingDescs[code] ?: return@withContext Result.failure(Exception("尚未读取到该设置"))
        val s = session ?: return@withContext Result.failure(Exception("相机未连接"))
        try {
            log("写入 ${def.label} = $newValue（0x%04X 类型 0x%04X getSet=%d）".format(code, desc.dataType, desc.getSet))
            val r = s.setDevicePropValue(code, desc.dataType, newValue)
            if (r.code != Ptp.RC_OK) {
                log("设置 ${def.label} 失败：0x%04X %s".format(r.code, Ptp.responseName(r.code)))
                val msg = when (r.code) {
                    Ptp.RC_ACCESS_DENIED -> "机身拒绝修改（当前拍摄模式或机身开关不允许）"
                    Ptp.RC_DEVICE_BUSY -> "相机忙，请稍后再试"
                    Ptp.RC_NIKON_INVALID_STATUS -> "当前相机状态不允许修改该项"
                    Ptp.RC_PARAMETER_NOT_SUPPORTED -> "机身不接受这个值"
                    else -> "机身未接受：${Ptp.responseName(r.code)}"
                }
                return@withContext Result.failure(Exception(msg))
            }
            val fresh = runCatching { s.getDevicePropDesc(code) }.getOrNull()
            if (fresh != null && fresh.dataType != 0) {
                settingDescs[code] = fresh
                val updated = fresh.toSetting(def)
                _cameraSettings.value = _cameraSettings.value.map { if (it.code == code) updated else it }
                applySettingToLens(code, fresh.currentValue)
                log("已设置 ${def.label} → ${updated.valueText}")
                return@withContext Result.success(updated.valueText)
            }
            applySettingToLens(code, newValue)
            val txt = formatSettingValue(def.format, newValue)
            log("已设置 ${def.label} → $txt")
            Result.success(txt)
        } catch (e: Exception) {
            log("设置 ${def.label} 异常：${e.message}")
            Result.failure(Exception("写入失败：${e.message ?: "请重试"}"))
        }
    }

    /** Mirrors a written exposure property into [LensState] so the cards update immediately. */
    private fun applySettingToLens(code: Int, newValue: Any?) {
        val n = (newValue as? Number) ?: return
        val cur = _lens.value
        _lens.value = when (code) {
            Ptp.PROP_FNUMBER -> cur.copy(fNumber = n.toDouble() / 100.0)
            Ptp.PROP_EXPOSURE_TIME -> cur.copy(exposureTimeSec = n.toDouble() / 10000.0)
            Ptp.PROP_EXPOSURE_INDEX -> cur.copy(iso = n.toInt())
            Ptp.PROP_EXPOSURE_BIAS -> cur.copy(exposureBiasEv = n.toDouble() / 1000.0)
            Ptp.PROP_EXPOSURE_PROGRAM -> cur.copy(exposureProgram = n.toInt())
            else -> cur
        }
    }

    private fun buildDemoSettings(): List<CameraSetting> {
        fun mk(code: Int, label: String, format: SettingFormat, values: List<Int>, cur: Int): CameraSetting =
            CameraSetting(
                code = code,
                label = label,
                valueText = formatSettingValue(format, cur),
                rawValue = cur,
                options = values.map { SettingOption(it, formatSettingValue(format, it), it == cur) },
                editable = true
            )
        val bias = 0
        return listOf(
            mk(
                Ptp.PROP_FNUMBER, "光圈", SettingFormat.APERTURE,
                listOf(350, 400, 450, 500, 560, 630, 710, 800), 450
            ),
            mk(
                Ptp.PROP_EXPOSURE_TIME, "快门", SettingFormat.SHUTTER,
                listOf(10, 20, 40, 80, 100, 200, 400, 1000), 40
            ),
            mk(
                Ptp.PROP_EXPOSURE_INDEX, "ISO", SettingFormat.ISO,
                listOf(100, 200, 320, 400, 500, 640, 800, 1250, 1600, 3200), 400
            ),
            mk(
                Ptp.PROP_EXPOSURE_BIAS, "曝光补偿", SettingFormat.BIAS,
                listOf(-2000, -1333, -1000, -667, -333, 0, 333, 667, 1000, 1333, 2000), bias
            ),
            mk(Ptp.PROP_EXPOSURE_PROGRAM, "曝光模式", SettingFormat.PROGRAM, listOf(1, 2, 3, 4), 3),
            mk(Ptp.PROP_METERING_MODE, "测光模式", SettingFormat.METERING, listOf(0x0001, 0x0002, 0x0003, 0x0004), 0x0002),
            mk(Ptp.PROP_FOCUS_MODE, "对焦模式", SettingFormat.FOCUS_MODE, listOf(0x0001, 0x0002), 0x0002)
        )
    }

    // ------------------------------------------------------------------ lens identity tracking

    private fun resetLensTracking() {
        lensSpec = null
        lensGen = 0
        lensViolations = 0
        lensObsMin = Double.MAX_VALUE
        lensObsMax = 0.0
    }

    /**
     * After connecting, the lens confirmed in the previous session is mounted on screen first.
     * The lens change happens while the camera is powered off, so this gives the 3D stage a
     * "last known lens" to start from; the first valid focal/aperture report then either keeps
     * it or triggers the swap animation.
     */
    private fun mountCachedLensOnConnect() {
        val cached = LensCatalog.byId(prefs.getString(KEY_LAST_LENS, null))
        lensSpec = cached
        lensGen = 1
        _lens.value = LensState(lensSpec = cached, lensGeneration = lensGen)
    }

    private fun saveLastLens(spec: LensSpec?) {
        if (spec == null || spec.id == "generic") return
        prefs.edit().putString(KEY_LAST_LENS, spec.id).apply()
    }

    /**
     * Feeds live focal length / aperture into the lens inference:
     *  - no lens known yet -> identify (slide-in animation, generation bump)
     *  - values impossible for the mounted lens -> lens changed -> identify the new one and bump
     *    the generation so the UI plays the 3D detach / attach animation
     *  - ambiguous values (e.g. 50 mm f/5.6 fits both lenses) -> keep the current lens
     */
    private fun applyLensTracking(st: LensState): LensState {
        val focal = st.focalLengthMm
        val ap = st.fNumber
        val cur = lensSpec
        if (focal == null || ap == null) {
            return st.copy(lensSpec = cur, lensGeneration = lensGen)
        }
        if (cur == null) {
            val hinted = lensApertureHint?.takeIf { LensCatalog.plausible(it, focal, ap) }
            val matched = hinted ?: LensCatalog.identify(focal, ap)
            val found = matched ?: LensCatalog.generic(focal, ap)
            lensSpec = found
            lensGen += 1
            lensViolations = 0
            lensObsMin = focal
            lensObsMax = focal
            saveLastLens(found)
            if (matched != null) {
                log("识别镜头：${found.name}（${"%.2f".format(focal)}mm f/${"%.2f".format(ap)}）")
            } else {
                log("未匹配到已建模镜头，使用通用模型：${found.name}（原始 0x5008/0x5007 折算 ${"%.2f".format(focal)}mm f/${"%.2f".format(ap)}）")
            }
            return st.copy(lensSpec = found, lensGeneration = lensGen)
        }
        if (LensCatalog.plausible(cur, focal, ap)) {
            // focal/aperture fit the current lens, but the aperture descriptor may say the
            // mounted lens is a different one (e.g. 50 mm f/1.8 shot at f/5 also fits the zoom)
            val hinted = lensApertureHint
            if (hinted != null && hinted.id != cur.id && LensCatalog.plausible(hinted, focal, ap)) {
                lensSpec = hinted
                lensGen += 1
                lensViolations = 0
                lensObsMin = focal
                lensObsMax = focal
                saveLastLens(hinted)
                log("按镜头光圈范围切换镜头：${cur.name} → ${hinted.name}（${"%.2f".format(focal)}mm f/${"%.2f".format(ap)}）")
                return st.copy(lensSpec = hinted, lensGeneration = lensGen)
            }
            lensViolations = 0
            if (focal < lensObsMin) lensObsMin = focal
            if (focal > lensObsMax) lensObsMax = focal
            return st.copy(lensSpec = cur, lensGeneration = lensGen)
        }
        lensViolations += 1
        if (lensViolations < 2) {
            // ignore a single odd reading (camera mid-write / mode switch)
            return st.copy(lensSpec = cur, lensGeneration = lensGen)
        }
        lensViolations = 0
        val hinted = lensApertureHint?.takeIf { LensCatalog.plausible(it, focal, ap) }
        val matched = hinted ?: LensCatalog.identify(focal, ap)
        val found = matched ?: LensCatalog.generic(focal, ap)
        if (found.id == cur.id) {
            return st.copy(lensSpec = cur, lensGeneration = lensGen)
        }
        if (matched == null) {
            log("镜头观测不匹配已建模镜头，改用通用模型（${"%.2f".format(focal)}mm f/${"%.2f".format(ap)}）")
        }
        lensSpec = found
        lensGen += 1
        lensObsMin = focal
        lensObsMax = focal
        saveLastLens(found)
        log("检测到镜头已更换：${cur.name} → ${found.name}（${focal}mm f/${ap}）")
        return st.copy(lensSpec = found, lensGeneration = lensGen)
    }

    // ------------------------------------------------------------------ catalog

    private var catalogJob: Job? = null

    /** Automatic first page per connection: only the newest N shots' metadata is read. */
    private val CATALOG_PAGE_SIZE = 50

    /** All object handles on the card, newest (highest) first; memory only, refreshed per pass. */
    @Volatile
    private var catalogHandles: IntArray = IntArray(0)

    private val _catalogMore = MutableStateFlow(0)

    /** How many files on the card are not loaded into the gallery yet (loaded on demand). */
    val catalogMore: StateFlow<Int> = _catalogMore

    private fun resetCatalogPaging() {
        catalogHandles = IntArray(0)
        _catalogMore.value = 0
    }

    @Volatile
    private var catalogRerun = false

    /** Whether the queued rerun should run quietly (only a manual refresh forces the UI state). */
    @Volatile
    private var catalogRerunQuiet = true

    @Volatile
    private var lastAutoCatalogAt = 0L

    /** Kick-off scan right after the PTP session opens (the first pass reads all metadata once). */
    private fun launchCatalog() {
        if (demoMode) return
        requestCatalogRefresh(quiet = false)
    }

    /** Manual pull-to-refresh (or the refresh button): handle-diff only, new files' metadata is read one by one. */
    fun refreshCatalog() {
        log("手动刷新图库")
        requestCatalogRefresh(quiet = false)
    }

    /**
     * Called periodically while the library is visible. Only GetObjectHandles is sent (one small
     * command); metadata is fetched solely for handles that appeared since last time, so old
     * photos are never re-read from the card. Skipped while the camera is busy (transfer, live
     * view, capture, original download) so it can never steal the session from active work.
     */
    fun autoRefreshCatalog() {
        if (demoMode) return
        // busy states: try again on the next poll tick (the throttle is not consumed)
        if (heavyIo || captureBusy || liveViewActive) return
        if (_connection.value !is ConnectionState.Connected || session == null) return
        val c = _catalog.value
        if (c is CatalogState.Loading) return
        if (catalogJob?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastAutoCatalogAt < 2500L) return
        lastAutoCatalogAt = now
        // a quiet check is only safe when the gallery already shows a loaded catalog; after an
        // error / empty list the retry must be visible (and rebuild the first page)
        val quiet = c is CatalogState.Loaded && _objects.value.isNotEmpty()
        requestCatalogRefresh(quiet)
    }

    private fun requestCatalogRefresh(quiet: Boolean) {
        if (demoMode) {
            if (quiet || catalogJob?.isActive == true) return
            catalogJob = appScope.launch {
                // simulated re-read so pull-to-refresh shows its loading state on emulators
                _catalog.value = CatalogState.Loading(0, _objects.value.size)
                delay(900)
                _catalog.value = CatalogState.Loaded(_objects.value.size)
                log("演示：目录刷新完成，共 ${_objects.value.size} 个文件")
            }
            return
        }
        if (catalogJob?.isActive == true) {
            // a pass is already running: queue another one; a manual refresh must NOT be
            // downgraded to a quiet pass, otherwise the UI never enters Loading and the
            // pull-to-refresh spinner would spin forever
            if (!quiet) catalogRerunQuiet = false
            catalogRerun = true
            return
        }
        catalogJob = appScope.launch {
            var runQuiet = quiet
            do {
                catalogRerun = false
                runCatalogPass(runQuiet)
                runQuiet = catalogRerunQuiet
                catalogRerunQuiet = true
            } while (catalogRerun && _connection.value is ConnectionState.Connected)
        }
    }

    /** Newest first by parsed capture date (any PTP layout), handle as tie-breaker/fallback. */
    private fun sortedByNewest(list: List<CameraObject>): List<CameraObject> =
        list.sortedWith(
            compareByDescending<CameraObject> { PhotoDates.epoch(it.dateRaw) ?: Long.MIN_VALUE }
                .thenByDescending { it.handle }
        ).distinctBy { it.handle } // one entry per object handle, never a duplicated shot

    /** Registers a handle as known so the next incremental pass doesn't re-fetch it as new. */
    private fun markHandleKnown(handle: Int) {
        val cur = catalogHandles
        if (cur.contains(handle)) return
        catalogHandles = intArrayOf(handle) + cur
    }

    private suspend fun runCatalogPass(quiet: Boolean, attempt: Int = 0) {
        val s = session ?: return
        if (_connection.value !is ConnectionState.Connected) return
        try {
            if (!quiet) _catalog.value = CatalogState.Loading(0, 0)
            waitForHeavyIo()
            if (session !== s) return
            // newest handles first; the card's directory is read once per pass (one command)
            val handles = s.getObjectHandles(storageId).sortedDescending()
            val existing = _objects.value
            if (existing.isEmpty()) {
                // first pass after connecting: only the newest CATALOG_PAGE_SIZE shots are read so
                // the SD card is not scanned end-to-end on every connection; the rest stay on the
                // card and are fetched page by page when the user taps "加载更多"
                catalogHandles = handles.toIntArray()
                val page = handles.take(CATALOG_PAGE_SIZE)
                _catalog.value = CatalogState.Loading(0, page.size)
                val out = ArrayList<CameraObject>(page.size)
                var done = 0
                var lastPublish = 0L
                for (h in page) {
                    if (heavyIo) {
                        waitForHeavyIo()
                        if (session !== s || _connection.value !is ConnectionState.Connected) return
                    }
                    try {
                        s.getObjectInfo(h).toCameraObject()?.let { out.add(applyStoredCaptureTime(it)) }
                    } catch (_: PtpException) {
                        // object disappeared or is unreadable: skip it
                    }
                    done++
                    val now = SystemClock.elapsedRealtime()
                    if (done == page.size || done % 6 == 0 || now - lastPublish > 200) {
                        lastPublish = now
                        _objects.value = out.toList()
                        _catalog.value = CatalogState.Loading(done, page.size)
                    }
                }
                val newest = sortedByNewest(out)
                out.clear()
                out.addAll(newest)
                _objects.value = out
                _catalog.value = CatalogState.Loaded(out.size)
                val remaining = (handles.size - page.size).coerceAtLeast(0)
                _catalogMore.value = remaining
                log("目录读取完成：读取最新 ${out.size} 张（存储卡共 ${handles.size} 个文件，其余 $remaining 个未加载，可点「加载更多」）")
                out.firstOrNull()?.let { o ->
                    log(
                        "目录首项（最新）：${o.filename}（格式 0x%04X）拍摄日期=「${o.captureDate}」".format(o.formatCode) +
                            "修改日期=「${o.modDate}」解析=${PhotoDates.day(o.dateRaw) ?: "失败"} ${o.width}×${o.height} 类型=${o.kind}"
                    )
                }
                runCatching { _storage.value = s.getStorageInfo(storageId) }
            } else {
                // incremental: the handle list is the only card access; metadata is fetched only
                // for handles that appeared since the last pass (or were never scanned), removed
                // handles are dropped. Handles already listed but not yet paged in stay unloaded.
                val remote = handles.toHashSet()
                val local = existing.mapTo(HashSet()) { it.handle }
                val known = catalogHandles.toHashSet()
                val removed = local.filter { it !in remote }
                val added = handles.filter { it !in known }.sortedDescending()
                catalogHandles = handles.toIntArray()
                // drop entries whose handle is about to be re-read, so a shot inserted by a live
                // capture can never end up twice (once with the name read during capture, once
                // with the final name from the catalog pass -> two identical photos in gallery)
                val addSet = added.toHashSet()
                var fresh = existing.filter { it.handle in remote && it.handle !in addSet }
                var addedObjects = 0
                val addedNames = ArrayList<String>()
                for (h in added) {
                    try {
                        var obj = s.getObjectInfo(h).toCameraObject()
                        if (obj != null) {
                            obj = applyStoredCaptureTime(obj)
                            if (PhotoDates.day(obj.dateRaw) == null) obj = recordCaptureTime(obj)
                            fresh = listOf(obj) + fresh
                            addedObjects++
                            addedNames.add("${obj.filename}#${obj.handle}")
                        }
                    } catch (_: PtpException) {
                    }
                }
                if (addedObjects > 0 || removed.isNotEmpty()) {
                    fresh = sortedByNewest(fresh)
                    _objects.value = fresh
                    log("增量刷新：新增 $addedObjects（${addedNames.joinToString("，")}），移除 ${removed.size}，当前 ${fresh.size} 个文件")
                    runCatching { _storage.value = s.getStorageInfo(storageId) }
                }
                _catalog.value = CatalogState.Loaded(fresh.size)
                val loadedNow = fresh.mapTo(HashSet()) { it.handle }
                _catalogMore.value = handles.count { it !in loadedNow }
                if (!quiet) log("图库刷新完成（检查 ${handles.size} 个句柄，已加载 ${fresh.size} 个）")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("读取目录失败：${e.message}")
            // the body is still flushing the buffer after a shot / writing the card: the USB
            // session times out. Heal it and retry the pass once instead of leaving the gallery
            // stuck with an error (observed on a real D7100 right after capture).
            if (e is PtpIoException && attempt == 0 && _connection.value is ConnectionState.Connected) {
                log("目录读取遇 USB 异常，尝试恢复会话后重试…")
                runCatching { healSession(s) }
                delay(300)
                if (session === s && _connection.value is ConnectionState.Connected) {
                    runCatalogPass(quiet, attempt = 1)
                    return
                }
            }
            if (!quiet && _connection.value is ConnectionState.Connected) {
                _catalog.value = CatalogState.Error(e.message ?: "读取目录失败")
            } else if (_catalog.value is CatalogState.Loading) {
                _catalog.value = CatalogState.Loaded(_objects.value.size)
            }
        }
    }

    /**
     * Loads the next page of shots from the card (the handles were already listed during the
     * first pass; only their metadata is read now). Triggered by the gallery's "加载更多".
     */
    fun loadMoreCatalog() {
        if (demoMode) return
        if (catalogJob?.isActive == true) return
        catalogJob = appScope.launch {
            try {
                val s = session ?: return@launch
                if (_connection.value !is ConnectionState.Connected) return@launch
                val loaded = _objects.value.mapTo(HashSet()) { it.handle }
                val next = catalogHandles.filter { it !in loaded }.take(CATALOG_PAGE_SIZE)
                if (next.isEmpty()) {
                    _catalogMore.value = 0
                    return@launch
                }
                log("加载更多：读取下一批 ${next.size} 张（已加载 ${loaded.size} / 共 ${catalogHandles.size}）")
                waitForHeavyIo()
                var fresh = _objects.value
                var added = 0
                for (h in next) {
                    if (session !== s || _connection.value !is ConnectionState.Connected) return@launch
                    if (heavyIo) waitForHeavyIo()
                    try {
                        val raw = s.getObjectInfo(h).toCameraObject() ?: continue
                        val obj = applyStoredCaptureTime(raw)
                        fresh = listOf(obj) + fresh
                        added++
                    } catch (_: PtpException) {
                    }
                }
                fresh = sortedByNewest(fresh)
                _objects.value = fresh
                _catalog.value = CatalogState.Loaded(fresh.size)
                val loadedNow = fresh.mapTo(HashSet()) { it.handle }
                _catalogMore.value = catalogHandles.count { it !in loadedNow }
                log("加载更多完成：新增 $added，已加载 ${fresh.size} / ${catalogHandles.size}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("加载更多失败：${e.message}")
            }
        }
    }

    private suspend fun waitForHeavyIo() {
        while (heavyIo) delay(200)
    }

    // ------------------------------------------------------------------ thumbnails

    private data class ThumbReq(val handle: Int, val deferred: CompletableDeferred<ImageBitmap?>)

    private val thumbChannel = Channel<ThumbReq>(Channel.UNLIMITED)
    private val thumbPending = ConcurrentHashMap<Int, CompletableDeferred<ImageBitmap?>>()
    private val thumbFailed: MutableSet<Int> = Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())
    private val thumbDir = File(appContext.cacheDir, "thumbs")
    private val thumbMemory = object : LruCache<Int, ImageBitmap>(THUMB_CACHE_BYTES) {
        override fun sizeOf(key: Int, value: ImageBitmap): Int = value.width * value.height * 4
    }

    private fun cacheThumb(handle: Int, bmp: Bitmap): ImageBitmap {
        val ib = bmp.asImageBitmap()
        thumbMemory.put(handle, ib)
        return ib
    }

    suspend fun loadThumb(handle: Int): ImageBitmap? {
        thumbMemory.get(handle)?.let { return it }
        if (thumbFailed.contains(handle)) return null
        val disk = File(thumbDir, "$handle.jpg")
        if (disk.exists() && disk.length() > 0) {
            val bmp = withContext(Dispatchers.IO) {
                val b = runCatching { decodeSampled(disk.readBytes(), 600) }.getOrNull()
                if (b == null) runCatching { disk.delete() }
                b
            }
            if (bmp != null) return cacheThumb(handle, bmp)
        }
        val deferred = thumbPending.computeIfAbsent(handle) {
            val d = CompletableDeferred<ImageBitmap?>()
            thumbChannel.trySend(ThumbReq(handle, d))
            d
        }
        return withTimeoutOrNull(30_000) { deferred.await() } ?: null
    }

    private suspend fun thumbWorker() {
        for (req in thumbChannel) {
            val d = req.deferred
            try {
                val mem = thumbMemory.get(req.handle)
                if (mem != null) {
                    d.complete(mem)
                    continue
                }
                waitForHeavyIo()
                val s = session
                if (s == null || _connection.value !is ConnectionState.Connected) {
                    d.complete(null)
                    continue
                }
                val bytes = runCatching { s.getThumb(req.handle) }.getOrNull()
                if (bytes == null || bytes.isEmpty()) {
                    thumbFailed.add(req.handle)
                    d.complete(null)
                    continue
                }
                // embedded thumbnails sometimes carry EXIF; free chance to learn the date
                runCatching { adoptExifDate(req.handle, bytes) }
                val bmp = decodeSampled(bytes, 600)
                if (bmp == null) {
                    thumbFailed.add(req.handle)
                    d.complete(null)
                    continue
                }
                runCatching {
                    thumbDir.mkdirs()
                    disk(thumbDir, "${req.handle}.jpg").writeBytes(bytes)
                }
                d.complete(cacheThumb(req.handle, bmp))
            } catch (e: Exception) {
                log("缩略图失败 #${req.handle}: ${e.message}")
                d.complete(null)
            } finally {
                thumbPending.remove(req.handle, d)
            }
        }
    }

    private fun disk(dir: File, name: String) = File(dir, name)

    // ------------------------------------------------------------------ viewers / previews

    /** Decoded medium-resolution previews (Nikon large thumb / camera thumb) for grid + placeholder. */
    private val quickMemory = object : LruCache<Int, ImageBitmap>(THUMB_CACHE_BYTES) {
        override fun sizeOf(key: Int, value: ImageBitmap): Int = value.width * value.height * 4
    }
    private val previewDir = File(appContext.cacheDir, "previews")
    private val videoDir = File(appContext.cacheDir, "videos")

    /**
     * Local playable copy of a camera movie for the detail viewer. With a real camera the file is
     * streamed once into the app cache; in demo mode a short synthetic clip is encoded on device.
     */
    suspend fun loadVideoFile(obj: CameraObject, onProgress: (Float) -> Unit): File? {
        val ext = obj.filename.substringAfterLast('.', "mp4").lowercase()
            .let { if (it == "mov" || it == "mp4" || it == "m4v") it else "mp4" }
        val f = File(videoDir, if (demoMode) "demo_${obj.handle}_v3.$ext" else "v_${obj.handle}.$ext")
        if (f.exists() && f.length() > 0) return f
        return withContext(Dispatchers.IO) {
            videoDir.mkdirs()
            try {
                if (demoMode) {
                    if (!DemoVideo.encode(f, 5)) {
                        runCatching { f.delete() }
                        log("演示视频生成失败")
                        return@withContext null
                    }
                } else {
                    val s = session ?: return@withContext null
                    if (_connection.value !is ConnectionState.Connected) return@withContext null
                    previewRunning = true
                    try {
                        downloadObject(s, obj, f, onProgress)
                    } finally {
                        previewRunning = false
                    }
                }
                log("视频已就绪：${obj.filename} (${Fmt.bytes(f.length())})")
                f
            } catch (e: Exception) {
                runCatching { f.delete() }
                log("视频加载失败：${e.message}")
                null
            }
        }
    }

    private fun putQuick(handle: Int, bmp: Bitmap): ImageBitmap {
        val ib = bmp.asImageBitmap()
        quickMemory.put(handle, ib)
        return ib
    }

    /**
     * Medium-resolution stand-in used by the grid cells and as the viewer placeholder while the
     * original downloads: the Nikon large thumbnail (0x90C4, JPEG around 1600 px, cached in
     * previewDir as [handle].lg.jpg) with the camera's small GetThumb image as fallback.
     * With [allowFetch] = false only cached data is used (no USB traffic for neighbour pages).
     */
    suspend fun loadHiThumb(obj: CameraObject, allowFetch: Boolean): ImageBitmap? {
        quickMemory.get(obj.handle)?.let { return it }
        return withContext(Dispatchers.IO) {
            quickMemory.get(obj.handle)?.let { return@withContext it }
            val lgFile = disk(previewDir, "${obj.handle}.lg.jpg")
            if (lgFile.exists() && lgFile.length() > 0) {
                val bytes = runCatching { lgFile.readBytes() }.getOrNull()
                val bmp = bytes?.let { decodeSampled(it, 1600) }
                if (bmp != null) return@withContext putQuick(obj.handle, bmp)
                runCatching { lgFile.delete() }
            }
            if (allowFetch && obj.kind != ObjectKind.VIDEO && !heavyIo &&
                _connection.value is ConnectionState.Connected
            ) {
                val s = session
                if (s != null && s.largeThumbSupported != false) {
                    val bytes = runCatching { s.getNikonLargeThumb(obj.handle) }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
                        runCatching { adoptExifDate(obj.handle, bytes) }
                        runCatching {
                            previewDir.mkdirs()
                            lgFile.writeBytes(bytes)
                        }
                        val bmp = decodeSampled(bytes, 1600)
                        if (bmp != null) return@withContext putQuick(obj.handle, bmp)
                    }
                }
            }
            loadThumb(obj.handle)
        }
    }

    /** Decoded originals for the viewer (up to FULL_MAX_DIM px, ARGB_8888). */
    private val fullMemory = object : LruCache<Int, ImageBitmap>(PREVIEW_CACHE_BYTES) {
        override fun sizeOf(key: Int, value: ImageBitmap): Int = value.width * value.height * 4
    }

    /**
     * Sharp original for the photo on screen, loaded on demand: the full JPEG (or NEF) is
     * downloaded once into the cache dir (progress reported) and decoded at up to [FULL_MAX_DIM]
     * px in ARGB_8888, so the picture is not limited by the camera's 1600 px embedded preview.
     * NEF uses its embedded JPEG; RAW data is never developed here.
     */
    suspend fun loadFullPreview(obj: CameraObject, onProgress: (Float) -> Unit): ImageBitmap? {
        if (obj.kind == ObjectKind.VIDEO) return loadThumb(obj.handle)
        fullMemory.get(obj.handle)?.let { return it }
        // demo shots are synthetic full-size JPEGs: the cached stand-in is already the best copy
        if (demoMode) return loadHiThumb(obj, allowFetch = false)
        return withContext(Dispatchers.IO) {
            fullMemory.get(obj.handle)?.let { return@withContext it }
            val f = disk(previewDir, "${obj.handle}.bin")
            // a leftover .part from a killed download is never trusted
            runCatching { disk(previewDir, "${obj.handle}.bin.part").delete() }
            var attempt = 0
            while (attempt < 2) {
                attempt++
                // 1) download when nothing (valid) is cached yet
                if (!f.exists() || f.length() == 0L) {
                    val s = session ?: return@withContext null
                    if (_connection.value !is ConnectionState.Connected) return@withContext null
                    previewRunning = true
                    try {
                        downloadObject(s, obj, f, onProgress)
                    } catch (e: CancellationException) {
                        runCatching { f.delete() }
                        throw e
                    } catch (e: Exception) {
                        runCatching { f.delete() }
                        log("原图下载失败（第 $attempt 次）：${obj.filename}：${e.message}")
                        if (attempt >= 2) return@withContext null
                        // heal a stuck PTP session once, then retry the download
                        previewRunning = false
                        runCatching { healSession(s) }
                        delay(200)
                        continue
                    } finally {
                        previewRunning = false
                    }
                }
                // 2) decode; a corrupt/partial cache file is deleted and fetched again once
                val bytes = runCatching { f.readBytes() }.getOrNull()
                val jpeg = bytes?.let {
                    if (obj.kind == ObjectKind.RAW) runCatching { RawPreview.extractJpeg(it) }.getOrNull() else it
                }
                // the original carries the real DateTimeOriginal; adopt it for undated shots
                if (jpeg != null && jpeg.size > 16) runCatching { adoptExifDate(obj.handle, jpeg) }
                val bmp = jpeg?.let { decodeSampled(it, FULL_MAX_DIM, Bitmap.Config.ARGB_8888) }
                if (bmp != null) {
                    val ib = bmp.asImageBitmap()
                    fullMemory.put(obj.handle, ib)
                    trimPreviewCache()
                    return@withContext ib
                }
                log("原图解码失败（第 $attempt 次）：${obj.filename}，${if (attempt < 2) "删除缓存后重新下载" else "放弃"}")
                runCatching { f.delete() }
            }
            null
        }
    }

    /**
     * Keeps the preview cache dir bounded: once it grows past [PREVIEW_DISK_BYTES] the oldest
     * cached files (and their in-memory copies) are dropped.
     */
    private fun trimPreviewCache() {
        try {
            val files = previewDir.listFiles()?.filter { it.isFile } ?: return
            var total = files.sumOf { it.length() }
            if (total <= PREVIEW_DISK_BYTES) return
            for (f in files.sortedBy { it.lastModified() }) {
                if (total <= PREVIEW_DISK_BYTES) break
                val len = f.length()
                if (runCatching { f.delete() }.getOrDefault(false)) {
                    total -= len
                    val h = f.name.substringBefore('.').toIntOrNull()
                    if (h != null) {
                        quickMemory.remove(h)
                        fullMemory.remove(h)
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------------ filtered copy export

    /**
     * Bakes the selected look into a new full-size JPEG and writes it to the phone gallery as
     * "<name>_<preset>.jpg" in Pictures/Tether. JPEG originals keep their EXIF block; NEF uses its
     * embedded JPEG. Returns the saved display name.
     */
    suspend fun exportFilteredCopy(obj: CameraObject, spec: FilterSpec, quality: Int = 92): String {
        if (spec.isIdentity) throw IOException("没有应用滤镜")
        val q = quality.coerceIn(40, 100)
        val srcIb = fullMemory.get(obj.handle) ?: loadFullPreview(obj) {}
            ?: throw IOException("原图还没准备好，请稍后再试")
        val src = srcIb.asAndroidBitmap()
        return withContext(Dispatchers.IO) {
            val filtered = PhotoFilters.render(src, spec)
            val out = java.io.ByteArrayOutputStream()
            filtered.compress(Bitmap.CompressFormat.JPEG, q, out)
            filtered.recycle()
            var bytes = out.toByteArray()
            if (obj.kind == ObjectKind.JPEG) {
                val head = readHead(disk(previewDir, "${obj.handle}.bin"), 160 * 1024)
                if (head != null) bytes = ExifLite.copyExif(head, bytes)
            }
            val base = obj.filename.substringBeforeLast('.').ifBlank { "IMG_${obj.handle}" }
            val name = "${base}_${spec.preset.id}.jpg"
            val saverObj = CameraObject(
                handle = obj.handle,
                filename = name,
                formatCode = Ptp.OFC_EXIF_JPEG,
                size = bytes.size.toLong(),
                width = src.width,
                height = src.height,
                captureDate = obj.captureDate,
                kind = ObjectKind.JPEG
            )
            val target = MediaSaver.create(appContext, saverObj)
            try {
                target.stream.write(bytes)
                MediaSaver.finalize(appContext, target)
            } catch (e: Exception) {
                MediaSaver.delete(appContext, target)
                throw e
            }
            recordSaved(bytes.size.toLong())
            log("已保存滤镜版 ${target.relativePath}/${target.displayName}（质量 $q）")
            target.displayName
        }
    }

    // ------------------------------------------------------------------ EXIF (flash details etc.)

    private val exifMemory = object : LruCache<Int, ExifLite.Photo>(64) {}

    /**
     * The body's PTP dates are unusable on some firmware and photos shot without USB never got a
     * phone time either. Every JPEG / large-thumbnail / original that passes through the app is
     * inspected for EXIF DateTimeOriginal; when found, the date is remembered for this file and
     * the gallery entry is re-sorted immediately.
     */
    private fun adoptExifDate(handle: Int, jpeg: ByteArray) {
        val cur = _objects.value.firstOrNull { it.handle == handle } ?: return
        if (PhotoDates.day(cur.dateRaw) != null) return
        val photo = runCatching { ExifLite.parse(jpeg) }.getOrNull() ?: return
        val raw = photo.dateTaken ?: return
        val day = PhotoDates.day(raw) ?: return
        val digits = raw.filter(Char::isDigit)
        if (digits.length < 14) return
        val stamp = day + "T" + digits.substring(8, 14)
        val base = cur.filename.substringBeforeLast('.').lowercase()
        val millis = runCatching {
            java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss", java.util.Locale.US).parse(stamp)?.time
        }.getOrNull()
        if (millis != null && base.isNotBlank()) {
            runCatching { captureTimesPrefs.edit().putLong(base, millis).apply() }
        }
        val updated = cur.copy(captureDate = stamp, modDate = stamp)
        _objects.value = sortedByNewest(_objects.value.map { if (it.handle == handle) updated else it })
        log("照片日期取自 EXIF：${updated.filename} → ${PhotoDates.pretty(stamp)}")
    }

    /**
     * Reads the EXIF block (flash settings, lens, exposure) of a shot from the bytes already
     * cached for its preview: the full download when present, otherwise the Nikon large thumbnail.
     * Never triggers a download; returns null when no EXIF-bearing bytes are cached yet.
     */
    suspend fun loadPhotoExif(obj: CameraObject): ExifLite.Photo? {
        if (obj.kind == ObjectKind.VIDEO) return null
        exifMemory.get(obj.handle)?.let { return it }
        return withContext(Dispatchers.IO) {
            val jpeg = exifJpegBytes(obj) ?: return@withContext null
            val photo = runCatching { ExifLite.parse(jpeg) }.getOrNull() ?: return@withContext null
            exifMemory.put(obj.handle, photo)
            photo
        }
    }

    private fun exifJpegBytes(obj: CameraObject): ByteArray? {
        val bin = disk(previewDir, "${obj.handle}.bin")
        if (obj.kind == ObjectKind.RAW) {
            if (!bin.exists() || bin.length() == 0L) return null
            val all = runCatching { bin.readBytes() }.getOrNull() ?: return null
            return runCatching { RawPreview.extractJpeg(all) }.getOrNull()
        }
        // EXIF lives in the APP1 segment directly after SOI: the first 96 KiB are enough
        if (bin.exists() && bin.length() > 0) return readHead(bin)
        val lg = disk(previewDir, "${obj.handle}.lg.jpg")
        if (lg.exists() && lg.length() > 0) return readHead(lg)
        return null
    }

    private fun readHead(f: File, max: Int = 96 * 1024): ByteArray? = runCatching {
        java.io.FileInputStream(f).use { ins ->
            val buf = ByteArray(minOf(f.length(), max.toLong()).toInt())
            var off = 0
            while (off < buf.size) {
                val n = ins.read(buf, off, buf.size - off)
                if (n <= 0) break
                off += n
            }
            if (off == buf.size) buf else buf.copyOf(off)
        }
    }.getOrNull()

    private fun downloadObject(s: PtpSession, obj: CameraObject, file: File, onProgress: (Float) -> Unit) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".part")
        try {
            FileOutputStream(tmp).use { out ->
                s.getObject(obj.handle, onProgress = { done, total ->
                    val t = if (total > 0) total else obj.size
                    if (t > 0) onProgress((done.toFloat() / t).coerceIn(0f, 1f))
                }, sink = { buf, len -> out.write(buf, 0, len) })
                out.flush()
            }
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            throw e
        }
    }

    private fun decodeSampled(bytes: ByteArray, maxDim: Int, config: Bitmap.Config = Bitmap.Config.RGB_565): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        } catch (_: Exception) {
            return null
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = config
        }
        return try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------ transfer queue

    private fun mutateTransfers(f: (List<TransferItem>) -> List<TransferItem>) {
        synchronized(transferLock) {
            _transfers.value = f(_transfers.value)
        }
    }

    private fun updateTransfer(handle: Int, transform: (TransferItem) -> TransferItem) {
        mutateTransfers { list -> list.map { if (it.handle == handle) transform(it) else it } }
    }

    private fun failActiveTransfers(reason: String) {
        mutateTransfers { list ->
            list.map {
                if (it.isActive) it.copy(state = TransferState.FAILED, error = reason, speedBps = 0) else it
            }
        }
    }

    fun enqueueTransfer(objs: List<CameraObject>) {
        if (objs.isEmpty()) return
        var added = false
        mutateTransfers { list ->
            val handles = objs.map { it.handle }.toSet()
            // a fresh request for the same photo replaces its stale failed / cancelled row
            val kept = list.filterNot {
                it.handle in handles && (it.state == TransferState.FAILED || it.state == TransferState.CANCELLED)
            }
            val activeHandles = kept.filter { it.isActive }.map { it.handle }.toSet()
            val fresh = objs.filter { it.handle !in activeHandles && kept.none { k -> k.handle == it.handle && k.state == TransferState.DONE } }
                .map { TransferItem(handle = it.handle, filename = it.filename, kind = it.kind, total = it.size) }
            if (fresh.isNotEmpty()) added = true
            kept + fresh
        }
        if (added) {
            log("加入传输队列：" + objs.joinToString("、") { it.filename })
            transferSignal.trySend(Unit)
            if (_connection.value is ConnectionState.Connected) {
                runCatching {
                    ContextCompat.startForegroundService(appContext, Intent(appContext, TransferService::class.java))
                }
            }
        }
    }

    /**
     * Deletes objects straight from the camera card (PTP DeleteObject 0x100B). Callers pass every
     * handle of a shot group so JPG + RAW are always removed together. Waits for transfers /
     * capture / live view to finish first (they own the PTP session), drops local caches and
     * refreshes the catalog afterwards. Returns how many files were actually deleted.
     */
    suspend fun deleteObjects(handles: List<Int>): Result<Int> = withContext(Dispatchers.IO) {
        if (handles.isEmpty()) return@withContext Result.success(0)
        log("删除请求：${handles.size} 个文件 #${handles.joinToString(",")}")
        if (demoMode) {
            _objects.value = _objects.value.filter { it.handle !in handles }
            _catalog.value = CatalogState.Loaded(_objects.value.size)
            log("演示：已从存储卡删除 ${handles.size} 个文件")
            return@withContext Result.success(handles.size)
        }
        val s = session
        if (s == null || _connection.value !is ConnectionState.Connected) {
            log("删除失败：相机未连接")
            return@withContext Result.failure(Exception("相机未连接"))
        }
        var deleted = 0
        var lastError: String? = null
        for (h in handles) {
            var waited = 0
            while ((heavyIo || captureBusy || liveViewActive) && waited < 150) {
                delay(100)
                waited++
            }
            val r = runCatching { s.deleteObject(h) }
            if (r.isSuccess) {
                deleted++
                thumbMemory.remove(h)
                quickMemory.remove(h)
                fullMemory.remove(h)
                thumbFailed.remove(h)
                runCatching { File(thumbDir, "$h.jpg").delete() }
            } else {
                val msg = r.exceptionOrNull()?.message ?: "删除失败"
                lastError = msg
                log("删除 #$h 失败：$msg")
            }
        }
        if (deleted > 0) {
            _objects.value = _objects.value.filter { it.handle !in handles }
            log("已从存储卡删除 $deleted 个文件")
            appScope.launch {
                delay(500)
                requestCatalogRefresh(quiet = true)
            }
        }
        if (deleted == 0 && lastError != null) Result.failure(Exception(lastError)) else Result.success(deleted)
    }

    fun cancelTransfer(handle: Int) {
        val cur = _transfers.value.firstOrNull { it.handle == handle } ?: return
        when (cur.state) {
            TransferState.QUEUED -> updateTransfer(handle) {
                it.copy(state = TransferState.CANCELLED, error = "已取消", speedBps = 0)
            }
            TransferState.RUNNING -> {
                cancelCurrent = true
                updateTransfer(handle) { it.copy(state = TransferState.CANCELLED, error = "已取消") }
            }
            else -> Unit
        }
    }

    /** Re-queues one failed (or cancelled) file; the worker picks it up immediately. */
    fun retryTransfer(handle: Int) {
        val cur = _transfers.value.firstOrNull { it.handle == handle } ?: return
        if (cur.state != TransferState.FAILED && cur.state != TransferState.CANCELLED) return
        log("重试传输：${cur.filename}")
        updateTransfer(handle) {
            it.copy(
                state = TransferState.QUEUED, transferred = 0, speedBps = 0, error = null,
                startedAt = 0L, savedName = null, savedLocation = null
            )
        }
        kickTransferWorker()
    }

    fun retryAllFailed() {
        val failed = _transfers.value.filter { it.state == TransferState.FAILED }
        if (failed.isEmpty()) return
        log("全部重试：${failed.size} 项")
        mutateTransfers { list ->
            list.map {
                if (it.state == TransferState.FAILED) it.copy(
                    state = TransferState.QUEUED, transferred = 0, speedBps = 0, error = null,
                    startedAt = 0L, savedName = null, savedLocation = null
                ) else it
            }
        }
        kickTransferWorker()
    }

    /** Dismisses one non-active row (failed / cancelled / done). */
    fun dismissTransfer(handle: Int) {
        mutateTransfers { list -> list.filter { it.handle != handle || it.isActive } }
    }

    fun clearFailedTransfers() {
        val n = _transfers.value.count { it.state == TransferState.FAILED }
        if (n > 0) log("清除失败传输：$n 项")
        mutateTransfers { list -> list.filter { it.state != TransferState.FAILED } }
    }

    /** Clears finished rows but keeps failed items so an error is never lost by accident. */
    fun clearFinishedTransfers() {
        val n = _transfers.value.count { it.state == TransferState.DONE }
        if (n > 0) log("清除已完成传输：$n 项")
        mutateTransfers { list ->
            list.filter { it.state == TransferState.RUNNING || it.state == TransferState.QUEUED || it.state == TransferState.FAILED }
        }
    }

    private fun kickTransferWorker() {
        transferSignal.trySend(Unit)
        if (_connection.value is ConnectionState.Connected) {
            runCatching {
                ContextCompat.startForegroundService(appContext, Intent(appContext, TransferService::class.java))
            }
        }
    }

    private suspend fun transferWorker() {
        for (sig in transferSignal) {
            while (true) {
                val next = _transfers.value.firstOrNull { it.state == TransferState.QUEUED } ?: break
                if (!demoMode && (_connection.value !is ConnectionState.Connected || session == null)) {
                    failActiveTransfers("相机未连接")
                    break
                }
                processTransfer(next.handle)
            }
        }
    }

    /**
     * Downloads one queued file. A failed attempt is healed (CloseSession → drain → reopen, then
     * a full USB re-open if still unresponsive) and retried once automatically, so one bad
     * transaction cannot poison the rest of the queue. A failure never blocks the worker: the item
     * becomes FAILED and can be retried or dismissed from the transfer screen.
     */
    private suspend fun processTransfer(handle: Int) {
        val item = _transfers.value.firstOrNull { it.handle == handle } ?: return
        if (item.state != TransferState.QUEUED) return
        if (demoMode) {
            processDemoTransfer(handle, item)
            return
        }
        updateTransfer(handle) {
            it.copy(
                state = TransferState.RUNNING, startedAt = System.currentTimeMillis(),
                error = null, speedBps = 0, transferred = 0
            )
        }
        transferRunning = true
        cancelCurrent = false
        var lastError: Throwable? = null
        try {
            for (attempt in 1..2) {
                val s = session
                if (s == null || _connection.value !is ConnectionState.Connected) {
                    lastError = IOException("相机未连接")
                    break
                }
                var target: MediaSaver.Target? = null
                var aborted = false
                try {
                    val obj = CameraObject(handle, item.filename, 0, item.total, 0, 0, "", item.kind)
                    val tgt = MediaSaver.create(appContext, obj)
                    target = tgt
                    val out = tgt.stream
                    var lastTime = 0L
                    var lastBytes = 0L
                    var speed = 0L
                    try {
                        s.getObject(handle, onProgress = { done, total ->
                            if (cancelCurrent) throw TransferAbortedException()
                            val now = System.currentTimeMillis()
                            if (now - lastTime >= 150 || done == total) {
                                if (lastTime > 0 && now > lastTime) {
                                    val inst = (done - lastBytes) * 1000L / (now - lastTime)
                                    speed = if (speed == 0L) inst else (speed * 2 + inst) / 3
                                }
                                lastTime = now
                                lastBytes = done
                                updateTransfer(handle) {
                                    it.copy(
                                        transferred = done,
                                        total = if (total > 0) total else it.total,
                                        speedBps = speed
                                    )
                                }
                            }
                        }, sink = { buf, len ->
                            if (cancelCurrent) throw TransferAbortedException()
                            out.write(buf, 0, len)
                        })
                    } catch (_: TransferAbortedException) {
                        aborted = true
                    }
                    if (aborted) {
                        MediaSaver.delete(appContext, tgt)
                        updateTransfer(handle) { it.copy(state = TransferState.CANCELLED, error = "已取消", speedBps = 0) }
                        healSession(s)
                        log("已取消传输：${item.filename}")
                        return
                    }
                    MediaSaver.finalize(appContext, tgt)
                    val savedBytes = _transfers.value.firstOrNull { it.handle == handle }?.total ?: item.total
                    recordSaved(savedBytes)
                    updateTransfer(handle) {
                        it.copy(
                            state = TransferState.DONE,
                            transferred = it.total,
                            speedBps = 0,
                            savedName = tgt.displayName,
                            savedLocation = tgt.relativePath
                        )
                    }
                    log("已保存 ${item.filename} → ${tgt.relativePath}/${tgt.displayName}")
                    if (_connection.value is ConnectionState.Connected) {
                        runCatching { _storage.value = s.getStorageInfo(storageId) }
                    }
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    target?.let { MediaSaver.delete(appContext, it) }
                    lastError = e
                    if (cancelCurrent) {
                        updateTransfer(handle) { it.copy(state = TransferState.CANCELLED, error = "已取消", speedBps = 0) }
                        healSession(s)
                        return
                    }
                    log("传输失败 ${item.filename}（第 $attempt 次）：${e.message}")
                    if (attempt >= 2) break
                    log("尝试恢复相机连接后重试 ${item.filename}…")
                    if (!healSession(s)) {
                        log("相机会话无法恢复，停止重试 ${item.filename}")
                        break
                    }
                    updateTransfer(handle) {
                        it.copy(transferred = 0, speedBps = 0, error = null, startedAt = System.currentTimeMillis())
                    }
                    delay(250)
                }
            }
            val err = lastError
            log("传输失败 ${item.filename}：${err?.message}")
            updateTransfer(handle) {
                it.copy(state = TransferState.FAILED, error = friendlyTransferError(err), speedBps = 0)
            }
        } finally {
            cancelCurrent = false
            transferRunning = false
        }
    }

    /** Heals the PTP session after a failed transfer: soft reopen, then full USB re-open if needed. */
    private fun healSession(s: PtpSession): Boolean {
        val soft = runCatching { s.recover() }.getOrDefault(false) && probeSession(s)
        if (soft) {
            log("已通过重开会话恢复相机连接")
            return true
        }
        log("重开会话未恢复，重建 USB 连接…")
        return hardRecoverSession()
    }

    private fun probeSession(s: PtpSession): Boolean = probeSessionWith(s)

    private fun probeSessionWith(s: PtpSession): Boolean = try {
        s.getStorageInfo(storageId)
        true
    } catch (_: Throwable) {
        false
    }

    /**
     * Rebuilds the USB transport and PTP session without clearing UI state (object list, transfer
     * rows). Equivalent to a replug for the endpoints, used when a failed transaction left the
     * camera refusing commands even after CloseSession.
     */
    private fun hardRecoverSession(): Boolean {
        val d = _device.value ?: return false
        val oldS = session
        val oldT = transport
        session = null
        transport = null
        runCatching { oldS?.closeSession() }
        runCatching { oldT?.close() }
        for (attempt in 1..2) {
            try {
                val t = PtpUsbTransport(usbManager, d)
                t.open(recover = attempt > 1)
                val s = PtpSession(t)
                s.openSession(8000)
                val info = runCatching { s.getDeviceInfo(6000) }.getOrNull()
                if (info != null) _deviceInfo.value = info
                if (!probeSessionWith(s)) {
                    runCatching { s.closeSession() }
                    runCatching { t.close() }
                    throw IOException("会话建立后仍无法读取存储卡信息")
                }
                session = s
                transport = t
                propTypes.clear()
                propDescriptorsLoaded = false
                runCatching { loadPropDescriptors(s) }
                log("USB 会话已重建（第 $attempt 次）")
                return true
            } catch (e: Exception) {
                log("重建 USB 会话失败（第 $attempt 次）：${e.message}")
                runCatching { session?.closeSession() }
                runCatching { transport?.close() }
                session = null
                transport = null
                Thread.sleep(220)
            }
        }
        return false
    }

    // ------------------------------------------------------------------ live view (Nikon 0x9201 / 0x9203)

    private val _cameraVideoMode = MutableStateFlow<Boolean?>(null)

    /**
     * Body photo/movie dial as reported by the camera while live view runs: true = movie dial,
     * false = photo dial, null = unknown (not probed / live view closed). Derived from bit 13 of
     * MovieRecProhibitCondition (0xD0A4), which the body sets while it is on the photo dial.
     */
    val cameraVideoMode: StateFlow<Boolean?> = _cameraVideoMode

    private val _liveView = MutableStateFlow(LiveViewState())
    val liveView: StateFlow<LiveViewState> = _liveView

    private var liveViewJob: Job? = null

    @Volatile
    private var liveViewActive = false

    /** Bumped on every start so a finishing old session never resets a newer one's state. */
    @Volatile
    private var liveViewToken = 0

    /**
     * Starts the live-view stream.
     *  - Real body: optional LiveViewProhibitCondition check (0xD1A4) → optional ChangeCameraMode(1)
     *    (0x90C2) → StartLiveView (0x9201, retried while DeviceBusy) → optional DeviceReady
     *    (0x90C8) → GetLiveViewImg (0x9203) loop. Each payload is a proprietary header + JPEG
     *    (see [LiveViewFrames]). Leaving sends EndLiveView (0x9202) and ChangeCameraMode(0).
     *  - Demo build: synthesised moving frames so the screen can be exercised on an emulator.
     */
    fun startLiveView() {
        val cur = liveViewJob
        if (cur != null && cur.isActive && !cur.isCancelled && liveViewActive &&
            _liveView.value.phase != LiveViewPhase.ERROR
        ) return
        liveViewActive = false
        cur?.cancel()
        if (!_recording.value.active && !_recording.value.busy) {
            if (_recording.value != RecordingState()) _recording.value = RecordingState()
        }
        liveViewActive = true
        liveViewToken++
        val token = liveViewToken
        _liveView.value = LiveViewState(phase = LiveViewPhase.STARTING)
        liveViewJob = appScope.launch {
            if (cur != null && cur.isActive) withTimeoutOrNull(6000) { cur.join() }
            if (token != liveViewToken) return@launch
            try {
                if (demoMode) runDemoLiveView() else runLiveViewSession()
            } finally {
                if (token == liveViewToken && _liveView.value.phase != LiveViewPhase.ERROR) {
                    _liveView.value = LiveViewState()
                }
            }
        }
    }

    /** Signals the loop to stop; EndLiveView is still sent by the loop's finally block. */
    fun stopLiveView() {
        liveViewActive = false
        liveViewJob?.cancel()
        if (demoMode && _recording.value.active) _recording.value = RecordingState()
    }

    /** Stops streaming and waits for the cleanup (EndLiveView / ChangeCameraMode(0)) to finish. */
    suspend fun stopLiveViewAndWait(timeoutMs: Long = 5000) {
        liveViewActive = false
        val j = liveViewJob
        j?.cancel()
        if (j != null && j.isActive) withTimeoutOrNull(timeoutMs) { j.join() }
        if (_liveView.value.phase != LiveViewPhase.ERROR) _liveView.value = LiveViewState()
    }

    /**
     * Sends Nikon AfDrive (0x90C1) while live view is active. The outcome is reported through
     * [LiveViewState.focusMessage] in plain Chinese; failures never throw into the UI.
     */
    fun liveViewFocus() {
        if (_liveView.value.focusing) return
        if (demoMode) {
            appScope.launch {
                _liveView.update { it.copy(focusing = true, focusMessage = null) }
                delay(650)
                _liveView.update { it.copy(focusing = false, focusMessage = "已合焦（演示）") }
                delay(1800)
                _liveView.update { if (it.focusMessage == "已合焦（演示）") it.copy(focusMessage = null) else it }
            }
            return
        }
        if (_liveView.value.phase != LiveViewPhase.STREAMING) return
        appScope.launch(Dispatchers.IO) {
            _liveView.update { it.copy(focusing = true, focusMessage = null) }
            try {
                val s = session ?: return@launch
                // Most bodies want one parameter (0xFFFFFFFF = drive now); some accept none.
                var code = -1
                for (params in listOf(intArrayOf(Ptp.NIKON_AF_NONE), IntArray(0))) {
                    val r = runCatching { s.tryOperation(Ptp.OP_NIKON_AF_DRIVE, params, 6000) }.getOrNull() ?: continue
                    code = r.code
                    log("对焦 AfDrive(参数 ${params.size}) → ${Ptp.responseName(code)}")
                    if (code == Ptp.RC_OK) break
                    if (code != Ptp.RC_PARAMETER_NOT_SUPPORTED && code != Ptp.RC_OPERATION_NOT_SUPPORTED &&
                        code != Ptp.RC_GENERAL_ERROR
                    ) break
                }
                val msg = when (code) {
                    Ptp.RC_OK -> {
                        val ops = _deviceInfo.value?.operations ?: emptySet()
                        if (Ptp.OP_NIKON_DEVICE_READY in ops) {
                            val deadline = SystemClock.elapsedRealtime() + 4000
                            while (SystemClock.elapsedRealtime() < deadline) {
                                val r = runCatching {
                                    s.tryOperation(Ptp.OP_NIKON_DEVICE_READY, IntArray(0), 1500)
                                }.getOrNull()
                                if (r == null || r.code == Ptp.RC_OK) break
                                if (r.code != Ptp.RC_DEVICE_BUSY) break
                                delay(80)
                            }
                        }
                        "对焦完成"
                    }
                    Ptp.RC_NIKON_OUT_OF_FOCUS -> "未合焦，请对准目标再试"
                    Ptp.RC_NIKON_HARDWARE_ERROR -> "未能对焦（可能处于手动对焦或超出对焦距离）"
                    Ptp.RC_NIKON_INVALID_STATUS -> "当前状态不能自动对焦"
                    Ptp.RC_ACCESS_DENIED -> "相机拒绝自动对焦"
                    Ptp.RC_OPERATION_NOT_SUPPORTED -> "该机身不支持 PTP 自动对焦"
                    Ptp.RC_DEVICE_BUSY -> "相机忙，请稍后再试"
                    -1 -> "相机没有回应自动对焦"
                    else -> "对焦未成功（${Ptp.responseName(code)}）"
                }
                _liveView.update { it.copy(focusing = false, focusMessage = msg) }
                delay(2200)
                _liveView.update { if (it.focusMessage == msg) it.copy(focusMessage = null) else it }
            } catch (e: Exception) {
                _liveView.update { it.copy(focusing = false, focusMessage = "对焦失败：${e.message ?: "请重试"}") }
            }
        }
    }

    /**
     * Takes one still while the live-view overlay is open: the stream is stopped first (Nikon
     * bodies refuse a capture with live view running), the normal capture pipeline runs and the
     * terminal [CaptureState] is returned; the caller may call [startLiveView] again afterwards.
     */
    suspend fun captureFromLiveView(): CaptureState {
        stopLiveViewAndWait()
        delay(240) // the body needs a moment after EndLiveView before accepting the shutter
        _capture.value = CaptureState.Idle
        capture()
        val deadline = SystemClock.elapsedRealtime() + 32_000
        while (SystemClock.elapsedRealtime() < deadline) {
            when (val st = _capture.value) {
                is CaptureState.Captured, is CaptureState.Error -> return st
                else -> delay(120)
            }
        }
        return CaptureState.Error("拍摄超时，请查看相机状态")
    }

    /**
     * Decodes one live-view JPEG straight to ARGB_8888 without the extra bounds pass of
     * [decodeSampled]; when [reuse] has the same dimensions and is mutable it is filled in place,
     * so a steady 30 fps stream performs zero bitmap allocations.
     */
    private fun decodeLiveFrame(jpeg: ByteArray, reuse: Bitmap?): Bitmap? {
        if (reuse != null && !reuse.isRecycled && reuse.isMutable) {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
                inBitmap = reuse
            }
            try {
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts)?.let { return it }
            } catch (_: Throwable) {
            }
        }
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
        }
        return try {
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun runLiveViewSession() = withContext(Dispatchers.IO) {
        val s = session
        if (s == null || _connection.value !is ConnectionState.Connected) {
            _liveView.value = LiveViewState(phase = LiveViewPhase.ERROR, error = "相机未连接")
            return@withContext
        }
        val ops = _deviceInfo.value?.operations ?: emptySet()
        val props = _deviceInfo.value?.properties ?: emptySet()
        var liveViewStarted = false
        var switchedMode = false
        var exitError: Pair<String, String?>? = null
        try {
            // 1) LiveViewProhibitCondition (0xD1A4): when exposed, non-zero explains the refusal.
            if (Ptp.PROP_NIKON_LIVE_VIEW_PROHIBIT in props) {
                val r = runCatching {
                    s.tryOperation(Ptp.OP_GET_DEVICE_PROP_VALUE, intArrayOf(Ptp.PROP_NIKON_LIVE_VIEW_PROHIBIT), 2000)
                }.getOrNull()
                val payload = r?.payload
                if (r != null && r.code == Ptp.RC_OK && payload != null && payload.size >= 4) {
                    val cond = PtpReader(payload).u32()
                    if (cond != 0L) {
                        exitError = "相机当前禁止实时取景" to
                            "禁止条件 0x%08X（常见原因：未插存储卡、相机正在处理拍摄、模式拨盘不在 P/A/S/M）".format(cond)
                    }
                }
            }
            // 3) StartLiveView (0x9201), retried while DeviceBusy. The body is intentionally NOT
            //    switched into PC-control mode (0x90C2) up front: while that flag is on the D7100
            //    ignores its own physical dials and buttons, so exposure could not be changed on
            //    the camera any more. Only if the plain StartLiveView is refused do we fall back
            //    to ChangeCameraMode(1) and try once more.
            suspend fun startLiveViewOnce(): Int {
                val deadline = SystemClock.elapsedRealtime() + 5000
                var lastCode = -1
                while (true) {
                    val r = runCatching { s.tryOperation(Ptp.OP_NIKON_START_LIVE_VIEW, IntArray(0), 5000) }.getOrNull()
                    if (r == null) return -1
                    lastCode = r.code
                    if (r.code == Ptp.RC_OK) return Ptp.RC_OK
                    if (r.code == Ptp.RC_DEVICE_BUSY && SystemClock.elapsedRealtime() < deadline) {
                        delay(120)
                        continue
                    }
                    return lastCode
                }
            }
            if (exitError == null) {
                var lastCode = startLiveViewOnce()
                if (lastCode == Ptp.RC_OK) {
                    liveViewStarted = true
                } else if (Ptp.OP_NIKON_CHANGE_CAMERA_MODE in ops) {
                    log("实时取景直接启动失败（${if (lastCode == -1) "无响应" else "0x%04X ${Ptp.responseName(lastCode)}".format(lastCode)}），尝试 ChangeCameraMode(1) 后重试")
                    val r = runCatching { s.tryOperation(Ptp.OP_NIKON_CHANGE_CAMERA_MODE, intArrayOf(1), 2500) }.getOrNull()
                    if (r?.code == Ptp.RC_OK) {
                        switchedMode = true
                        lastCode = startLiveViewOnce()
                        if (lastCode == Ptp.RC_OK) liveViewStarted = true
                    } else {
                        log("实时取景：ChangeCameraMode(1) → ${r?.let { Ptp.responseName(it.code) } ?: "无响应"}")
                    }
                }
                if (!liveViewStarted) {
                    exitError = if (lastCode == -1) {
                        "相机没有响应实时取景请求" to null
                    } else {
                        liveViewStartFailure(lastCode)
                    }
                    log("实时取景启动失败：${if (lastCode == -1) "无响应" else "0x%04X ${Ptp.responseName(lastCode)}".format(lastCode)}")
                }
            }
            if (exitError != null) return@withContext
            log("实时取景已启动（ChangeCameraMode=$switchedMode）")
            // photo/movie lever diagnostics: dump the descriptor and a direct read once
            val mpPayload = runCatching { s.getDevicePropDescPayload(Ptp.PROP_NIKON_MOVIE_PROHIBIT) }.getOrNull()
            if (mpPayload != null) {
                val mpDesc = runCatching { PtpSession.parsePropDesc(mpPayload) }.getOrNull()
                log(
                    "0xD0A4 描述符 %dB 当前=%s 原始=[%s]".format(
                        mpPayload.size, mpDesc?.currentValue?.toString() ?: "?",
                        mpPayload.take(36).joinToString(" ") { "%02X".format(it) }
                    )
                )
            } else {
                val direct = runCatching {
                    s.getDevicePropValue(Ptp.PROP_NIKON_MOVIE_PROHIBIT, Ptp.DT_UINT32)
                }.getOrNull()
                log("0xD0A4 描述符不可用，直接读取=${direct ?: "失败"}")
            }

            // 4) DeviceReady (0x90C8) best effort when the body advertses it.
            if (Ptp.OP_NIKON_DEVICE_READY in ops) {
                val deadline = SystemClock.elapsedRealtime() + 3000
                while (SystemClock.elapsedRealtime() < deadline) {
                    val r = runCatching { s.tryOperation(Ptp.OP_NIKON_DEVICE_READY, IntArray(0), 1500) }.getOrNull()
                    if (r == null || r.code == Ptp.RC_OK) break
                    if (r.code != Ptp.RC_DEVICE_BUSY) break
                    delay(60)
                }
            }

            // 5) Frame loop. Two reused bitmaps eliminate per-frame allocations; the fps value is
            //    computed from a sliding window of the last 12 timestamps and published at most
            //    every 500 ms so the UI digits do not flicker every frame.
            val frameBufs = arrayOfNulls<Bitmap>(2)
            var frameSlot = 0
            val frameTimes = LongArray(12)
            var timeCount = 0
            var timeHead = 0
            var lastStatsAt = 0L
            var count = 0
            var notLiveCount = 0
            var ioFailures = 0
            var lastSettingPollAt = 0L
            var movieProbeLogged = false
            // photo/movie lever: verdict from 0xD0A4 bit 13 (kept for the frame-aspect fallback)
            var movieByCond: Boolean? = null
            var lastCondRaw: Long? = null
            // frame-rate diagnosis: time spent waiting for a frame, decoding it and polling the
            // body settings, logged once per ~4 s so a low fps can be attributed to the camera,
            // the decoder or our own polling (state snapshot also carries fps in live=...)
            var perfStart = SystemClock.elapsedRealtime()
            var perfFrames = 0
            var perfWaitMs = 0L
            var perfDecodeMs = 0L
            var perfPollMs = 0L
            while (liveViewActive && _connection.value is ConnectionState.Connected) {
                if (!isActive) break
                // the home poll is paused while live view owns the PTP session, but the user may
                // turn the physical dials on the body: re-read the settings about once a second
                // so the parameter boxes follow the camera (7 quick GetDevicePropValue calls)
                val pollNow = SystemClock.elapsedRealtime()
                if (pollNow - lastSettingPollAt >= 3000L) {
                    lastSettingPollAt = pollNow
                    val pollT0 = SystemClock.elapsedRealtime()
                    val polled = HashMap<Int, Any>()
                    for (def in SETTING_DEFS) {
                        val type = propTypes[def.code] ?: continue
                        val v = runCatching { s.getDevicePropValue(def.code, type) }.getOrNull() as? Number
                            ?: continue
                        polled[def.code] = v
                    }
                    if (polled.isNotEmpty()) {
                        syncSettingValues(polled)
                        for ((code, v) in polled) applySettingToLens(code, v)
                    }
                    // body photo/movie lever: bit 13 of MovieRecProhibitCondition is set in the
                    // photo position, so the UI can follow the physical lever automatically
                    val recCond = readMovieProhibit(s)
                    if (recCond != null) {
                        movieProbeLogged = true
                        val onMovieDial = (recCond and (1L shl 13)) == 0L
                        movieByCond = onMovieDial
                        if (lastCondRaw != recCond) {
                            lastCondRaw = recCond
                            log(
                                "0xD0A4=0x%08X bit13=%d → %s".format(
                                    recCond, (recCond ushr 13) and 1L, if (onMovieDial) "视频档(按位判断)" else "照片档(按位判断)"
                                )
                            )
                        }
                    } else if (!movieProbeLogged) {
                        movieProbeLogged = true
                        log("无法读取 0xD0A4（MovieRecProhibitCondition），改用实时取景画面比例判断照片/视频档")
                    }
                    perfPollMs += SystemClock.elapsedRealtime() - pollT0
                }
                val frameT0 = SystemClock.elapsedRealtime()
                val pkt: PtpPacket = try {
                    s.tryOperation(Ptp.OP_NIKON_GET_LIVE_VIEW_IMG, IntArray(0), 2500)
                } catch (e: Exception) {
                    ioFailures++
                    log("实时取景取帧异常（$ioFailures）：${e.message}")
                    if (ioFailures >= 3) {
                        exitError = "实时取景取帧失败" to (e.message ?: "USB 传输错误")
                        break
                    }
                    delay(140)
                    continue
                }
                perfWaitMs += SystemClock.elapsedRealtime() - frameT0
                when (pkt.code) {
                    Ptp.RC_OK -> {
                        ioFailures = 0
                        notLiveCount = 0
                        val jpeg = pkt.payload?.let { LiveViewFrames.extractJpeg(it) }
                        if (jpeg != null) {
                            val now = SystemClock.elapsedRealtime()
                            frameTimes[timeHead] = now
                            timeHead = (timeHead + 1) % frameTimes.size
                            if (timeCount < frameTimes.size) timeCount++
                            val windowFps = if (timeCount >= 2) {
                                val newestIdx = (timeHead - 1 + frameTimes.size) % frameTimes.size
                                val oldestIdx = if (timeCount < frameTimes.size) 0 else timeHead
                                val dt = frameTimes[newestIdx] - frameTimes[oldestIdx]
                                if (dt > 0) (timeCount - 1) * 1000f / dt else 0f
                            } else 0f
                            // alternate between two buffers so the UI never draws the one being written
                            frameSlot = 1 - frameSlot
                            val reuse = frameBufs[frameSlot]
                            val decT0 = SystemClock.elapsedRealtime()
                            val bmp = decodeLiveFrame(jpeg, reuse)
                            perfDecodeMs += SystemClock.elapsedRealtime() - decT0
                            if (bmp != null) {
                                frameBufs[frameSlot] = bmp
                                count++
                                perfFrames++
                                // photo/movie lever: in movie mode the D7100 live-view JPEG is 16:9
                                // (≈1.78), in photo mode 3:2 (≈1.51). The frame shape is the more
                                // reliable signal; 0xD0A4 bit 13 is the fallback.
                                val ratio = bmp.width.toFloat() / bmp.height.toFloat()
                                val byFrame: Boolean? = when {
                                    ratio >= 1.65f -> true
                                    ratio <= 1.56f -> false
                                    else -> null
                                }
                                val decided = byFrame ?: movieByCond
                                if (decided != null && _cameraVideoMode.value != decided) {
                                    _cameraVideoMode.value = decided
                                    log(
                                        "机身照片/视频档切换：%s（帧 ${bmp.width}×${bmp.height} 比例 %.2f → %s，0xD0A4 → %s）".format(
                                            if (decided) "视频档" else "照片档",
                                            ratio,
                                            byFrame?.let { if (it) "视频" else "照片" } ?: "不确定",
                                            movieByCond?.let { if (it) "视频" else "照片" } ?: "不可用"
                                        )
                                    )
                                }
                                // record the body's live-view JPEG size once (the frame size is
                                // fixed by the camera firmware, 0x9203 takes no parameter)
                                if (count == 1) log("实时取景首帧：${bmp.width}×${bmp.height} JPEG ${jpeg.size} 字节")
                                val cur = _liveView.value
                                val publishStats = lastStatsAt == 0L || now - lastStatsAt >= 500L
                                if (publishStats) lastStatsAt = now
                                _liveView.value = LiveViewState(
                                    phase = LiveViewPhase.STREAMING,
                                    frame = bmp.asImageBitmap(),
                                    frameWidth = bmp.width,
                                    frameHeight = bmp.height,
                                    fps = if (publishStats) windowFps else cur.fps,
                                    frames = count,
                                    focusing = cur.focusing,
                                    focusMessage = cur.focusMessage
                                )
                            }
                        }
                        val perfNow = SystemClock.elapsedRealtime()
                        val perfElapsed = perfNow - perfStart
                        if (perfElapsed >= 4000L && perfFrames > 0) {
                            val secs = perfElapsed / 1000.0
                            log(
                                "实时取景性能：%.1f fps（%d 帧/%d ms）读帧均 %.0f ms 解码均 %.0f ms 轮询 %d ms（%d 帧）"
                                    .format(
                                        java.util.Locale.US,
                                        perfFrames / secs,
                                        perfFrames,
                                        perfElapsed,
                                        perfWaitMs.toDouble() / perfFrames,
                                        perfDecodeMs.toDouble() / perfFrames,
                                        perfPollMs,
                                        perfFrames
                                    )
                            )
                            perfStart = perfNow
                            perfFrames = 0
                            perfWaitMs = 0L
                            perfDecodeMs = 0L
                            perfPollMs = 0L
                        }
                    }
                    Ptp.RC_DEVICE_BUSY, Ptp.RC_NIKON_NOT_LIVE_VIEW -> {
                        notLiveCount++
                        if (notLiveCount > 90 && _liveView.value.phase != LiveViewPhase.STREAMING) {
                            exitError = "实时取景没有输出画面" to
                                "机身接受了启动命令但未返回画面（可能仍在回放/菜单界面，或当前模式不支持）"
                            break
                        }
                        delay(15)
                    }
                    else -> {
                        exitError = liveViewStartFailure(pkt.code)
                        break
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            exitError = "实时取景中断" to (e.message ?: "未知错误")
        } finally {
            _cameraVideoMode.value = null
            // leaving live view while recording: stop the clip first so the file is finalised
            if (_recording.value.active || _recording.value.busy) {
                log("退出取景，自动停止录像…")
                val r = runCatching { s.tryOperation(Ptp.OP_NIKON_END_MOVIE_REC, IntArray(0), 6000) }.getOrNull()
                log("自动停止录像：${r?.let { Ptp.responseName(it.code) } ?: "无响应"}")
                restoreAppMode(s)
                if (_recording.value.active) {
                    _recording.value = RecordingState()
                }
                appScope.launch {
                    delay(1100)
                    requestCatalogRefresh(quiet = true)
                }
            }
            if (liveViewStarted) {
                val r = runCatching { s.tryOperation(Ptp.OP_NIKON_END_LIVE_VIEW, IntArray(0), 2000) }.getOrNull()
                log("实时取景已结束：EndLiveView → ${r?.let { Ptp.responseName(it.code) } ?: "无响应"}")
            }
            if (switchedMode) {
                runCatching { s.tryOperation(Ptp.OP_NIKON_CHANGE_CAMERA_MODE, intArrayOf(0), 1500) }
            }
            val err = exitError
            if (err != null) {
                _liveView.value = LiveViewState(phase = LiveViewPhase.ERROR, error = err.first, detail = err.second)
            } else if (_liveView.value.phase != LiveViewPhase.ERROR) {
                _liveView.value = LiveViewState()
            }
        }
    }

    /** Synthetic live view for demo builds: moving sun, hills and a sliding marker (~11 fps). */
    private suspend fun runDemoLiveView() = coroutineScope {
        delay(450)
        val w = 720
        val h = 480
        val sky = LinearGradient(
            0f, 0f, 0f, h * 0.85f,
            intArrayOf(0xFF35548A.toInt(), 0xFF8E86A6.toInt(), 0xFFF0B072.toInt()),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        val frameTimes = LongArray(12)
        var timeCount = 0
        var timeHead = 0
        var lastStatsAt = 0L
        var i = 0
        while (isActive) {
            val t = i * 0.11f
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = sky
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
            p.shader = null
            // sun drifting across the sky
            p.color = Color.rgb(255, 226, 170)
            c.drawCircle(w * 0.5f + sin(t) * w * 0.24f, h * 0.40f + cos(t * 0.6f) * h * 0.03f, 46f, p)
            // hills
            val hills = Path().apply {
                moveTo(0f, h * 0.74f)
                quadTo(w * 0.20f, h * 0.60f, w * 0.42f, h * 0.72f)
                quadTo(w * 0.64f, h * 0.84f, w * 0.80f, h * 0.68f)
                quadTo(w * 0.92f, h * 0.60f, w.toFloat(), h * 0.70f)
                lineTo(w.toFloat(), h.toFloat())
                lineTo(0f, h.toFloat())
                close()
            }
            p.color = Color.rgb(36, 44, 64)
            c.drawPath(hills, p)
            // foreground road + sliding marker so the motion is obvious on screen
            p.color = Color.rgb(22, 26, 36)
            c.drawRect(0f, h * 0.84f, w.toFloat(), h.toFloat(), p)
            p.color = Color.argb(240, 255, 255, 255)
            val dotX = 44f + ((i * 11) % (w - 88))
            c.drawCircle(dotX, h * 0.90f, 9f, p)
            p.color = Color.argb(190, 255, 255, 255)
            p.textSize = 23f
            c.drawText("LIVE VIEW · 演示画面", 26f, 45f, p)
            val now = SystemClock.elapsedRealtime()
            frameTimes[timeHead] = now
            timeHead = (timeHead + 1) % frameTimes.size
            if (timeCount < frameTimes.size) timeCount++
            val windowFps = if (timeCount >= 2) {
                val newestIdx = (timeHead - 1 + frameTimes.size) % frameTimes.size
                val oldestIdx = if (timeCount < frameTimes.size) 0 else timeHead
                val dt = frameTimes[newestIdx] - frameTimes[oldestIdx]
                if (dt > 0) (timeCount - 1) * 1000f / dt else 0f
            } else 0f
            i++
            val cur = _liveView.value
            val publishStats = lastStatsAt == 0L || now - lastStatsAt >= 500L
            if (publishStats) lastStatsAt = now
            _liveView.value = LiveViewState(
                phase = LiveViewPhase.STREAMING,
                frame = bmp.asImageBitmap(),
                frameWidth = w,
                frameHeight = h,
                fps = if (publishStats) windowFps else cur.fps,
                frames = i,
                focusing = cur.focusing,
                focusMessage = cur.focusMessage
            )
            delay(85)
        }
    }

    // ------------------------------------------------------------------ movie recording (Nikon 0x920A / 0x920B)

    private val _recording = MutableStateFlow(RecordingState())
    val recording: StateFlow<RecordingState> = _recording

    private var recordBaseline: Set<Int> = emptySet()
    private var recordPrevAppMode: Int? = null

    /**
     * Starts in-camera movie recording (StartMovieRecInCard 0x920A). On Nikon DSLRs like the D7100
     * the physical live-view lever has to be on the movie (video) position first; the body then
     * reports that in MovieRecProhibitionCondition (0xD0A4 bit 13) or rejects the command with
     * 0xA004. ApplicationMode (0xD1F0) is switched to 1 first (older bodies require this; newer
     * bodies may expose ChangeApplicationMode 0x9435 instead). Demo builds simulate the state.
     */
    fun startLiveRecording() {
        val cur = _recording.value
        if (cur.busy || cur.active) return
        _recording.value = RecordingState(busy = true)
        appScope.launch {
            val res = withContext(NonCancellable) { startRecordingInternal() }
            res.fold(
                onSuccess = {
                    _recording.value = RecordingState(
                        active = true,
                        startedAt = SystemClock.elapsedRealtime()
                    )
                },
                onFailure = { e ->
                    log("开始录像失败：${e.message}")
                    _recording.value = RecordingState(
                        resultText = e.message ?: "无法开始录像",
                        resultOk = false
                    )
                    delay(3600)
                    if (!_recording.value.active && !_recording.value.busy &&
                        _recording.value.resultText != null && !_recording.value.resultOk
                    ) {
                        _recording.value = RecordingState()
                    }
                }
            )
        }
    }

    /** Stops recording (EndMovieRec 0x920B), waits for the clip to appear on the card and reports it. */
    fun stopLiveRecording() {
        val cur = _recording.value
        if (!cur.active || cur.busy) return
        _recording.value = cur.copy(busy = true)
        appScope.launch {
            val res = withContext(NonCancellable) { stopRecordingInternal(cur.startedAt) }
            res.fold(
                onSuccess = { text ->
                    _recording.value = RecordingState(resultText = text, resultOk = true)
                },
                onFailure = { e ->
                    log("结束录像失败：${e.message}")
                    _recording.value = RecordingState(
                        resultText = e.message ?: "停止录像失败",
                        resultOk = false
                    )
                }
            )
            delay(4600)
            if (!_recording.value.busy && !_recording.value.active) {
                _recording.value = RecordingState()
            }
        }
    }

    private suspend fun startRecordingInternal(): Result<Unit> {
        if (demoMode) {
            delay(320)
            return Result.success(Unit)
        }
        if (_liveView.value.phase != LiveViewPhase.STREAMING) {
            return Result.failure(IOException("实时取景还没准备好，请等画面出现后再录像"))
        }
        val s = session ?: return Result.failure(IOException("相机未连接"))
        try {
            // 1) MovieRecProhibitionCondition: tells exactly what blocks recording on this body
            val cond = readPropNumber(s, Ptp.PROP_NIKON_MOVIE_PROHIBIT)
            if (cond != null && cond != 0L) {
                log("录像禁止条件：0x%08X".format(cond))
                return Result.failure(IOException(movieProhibitText(cond)))
            }
            // 2) ApplicationMode (0xD1F0) must be 1 before StartMovieRecInCard
            val app = readPropNumber(s, Ptp.PROP_NIKON_APPLICATION_MODE)
            if (app != null && app.toInt() != 1) {
                val code = writePropNumber(s, Ptp.PROP_NIKON_APPLICATION_MODE, 1, Ptp.DT_UINT8)
                if (code == Ptp.RC_OK) {
                    recordPrevAppMode = app.toInt()
                    log("录像：已进入应用控制模式（0xD1F0=1）")
                } else {
                    log("录像：设置 ApplicationMode 失败（${Ptp.responseName(code)}）")
                    val ops = _deviceInfo.value?.operations ?: emptySet()
                    if (Ptp.OP_NIKON_CHANGE_APP_MODE in ops) {
                        val r2 = runCatching {
                            s.tryOperation(Ptp.OP_NIKON_CHANGE_APP_MODE, intArrayOf(1), 2500)
                        }.getOrNull()
                        if (r2?.code == Ptp.RC_OK) recordPrevAppMode = 0
                    }
                }
            }
            // 3) remember which clips already exist so the new one can be found after stopping
            recordBaseline = runCatching { s.getObjectHandles(storageId).toSet() }.getOrDefault(emptySet())
            // 4) StartMovieRecInCard (some bodies want one zero parameter)
            var r = s.tryOperation(Ptp.OP_NIKON_START_MOVIE_REC, IntArray(0), 6000)
            if (r.code == Ptp.RC_PARAMETER_NOT_SUPPORTED) {
                r = s.tryOperation(Ptp.OP_NIKON_START_MOVIE_REC, intArrayOf(0), 6000)
            }
            if (r.code != Ptp.RC_OK) {
                restoreAppMode(s)
                log("开始录像失败：0x%04X %s".format(r.code, Ptp.responseName(r.code)))
                return Result.failure(IOException(recordErrorText(r.code, starting = true)))
            }
            log("开始录像：StartMovieRecInCard 成功")
            return Result.success(Unit)
        } catch (e: Exception) {
            log("开始录像异常：${e.message}")
            restoreAppMode(s)
            return Result.failure(IOException("无法开始录像：${e.message ?: "请重试"}"))
        }
    }

    private suspend fun stopRecordingInternal(startedAt: Long): Result<String> {
        if (demoMode) {
            delay(300)
            val sec = ((SystemClock.elapsedRealtime() - startedAt) / 1000).coerceAtLeast(1)
            // fabricate a new movie on the virtual card so it shows up in the gallery (the 3 s
            // sample clip is encoded lazily when the viewer opens it)
            val handle = ++demoHandleSeq
            val name = "DSC_$handle.MOV"
            val obj = CameraObject(
                handle = handle,
                filename = name,
                formatCode = 0,
                size = 48_000_000L,
                width = 1920,
                height = 1080,
                captureDate = "20261231T103000",
                kind = ObjectKind.VIDEO
            )
            _objects.value = listOf(obj) + _objects.value
            if (_catalog.value is CatalogState.Loaded) {
                _catalog.value = CatalogState.Loaded(_objects.value.size)
            }
            log("演示：录像已保存 ${name}（${sec} 秒）")
            return Result.success("录像已保存：$name（${sec} 秒，演示）")
        }
        val s = session ?: return Result.failure(IOException("相机未连接"))
        try {
            val r = s.tryOperation(Ptp.OP_NIKON_END_MOVIE_REC, IntArray(0), 9000)
            restoreAppMode(s)
            if (r.code != Ptp.RC_OK) {
                log("结束录像失败：0x%04X %s".format(r.code, Ptp.responseName(r.code)))
                return Result.failure(IOException(recordErrorText(r.code, starting = false)))
            }
            log("结束录像：EndMovieRec 成功，等待文件写入存储卡…")
            val durSec = ((SystemClock.elapsedRealtime() - startedAt) / 1000).coerceAtLeast(0)
            val durText = "%02d:%02d".format(durSec / 60, durSec % 60)
            val deadline = SystemClock.elapsedRealtime() + 9000
            var found: CameraObject? = null
            while (SystemClock.elapsedRealtime() < deadline) {
                val handles = runCatching { s.getObjectHandles(storageId) }.getOrNull()
                if (handles != null) {
                    val fresh = handles.filter { it !in recordBaseline }.sortedDescending()
                    for (h in fresh) {
                        val obj = runCatching { s.getObjectInfo(h) }.getOrNull()?.toCameraObject()
                        if (obj != null && obj.kind == ObjectKind.VIDEO) {
                            found = obj
                            break
                        }
                    }
                    if (found != null) break
                }
                delay(400)
            }
            val rawFound = found
            val obj = rawFound?.let { o ->
                if (PhotoDates.day(o.dateRaw) != null) o else recordCaptureTime(o)
            }
            if (obj != null) {
                markHandleKnown(obj.handle)
                _objects.value = listOf(obj) + _objects.value.filter { it.handle != obj.handle }
                runCatching { _storage.value = s.getStorageInfo(storageId) }
                log("录像已保存：${obj.filename}（${Fmt.bytes(obj.size)}，时长约 $durText）")
                requestCatalogRefresh(quiet = true)
                return Result.success("录像已保存：${obj.filename}（$durText）")
            }
            log("录像已停止（未立即找到新文件，稍后自动刷新图库）")
            requestCatalogRefresh(quiet = true)
            return Result.success("录像已停止（$durText），文件写入后会在图库出现")
        } catch (e: Exception) {
            log("结束录像异常：${e.message}")
            return Result.failure(IOException("停止录像失败：${e.message ?: "请重试"}"))
        }
    }

    private suspend fun readPropNumber(s: PtpSession, code: Int): Long? {
        val d = runCatching { s.getDevicePropDesc(code) }.getOrNull() ?: return null
        return (d.currentValue as? Number)?.toLong()
    }

    /**
     * MovieRecProhibitCondition (0xD0A4): bit 13 = the physical photo/movie lever sits in the
     * photo position, so a clear bit means movie mode. Reads the value straight (one short
     * round-trip, no descriptor parsing) and only falls back to GetDevicePropDesc if the body
     * refuses the direct read.
     */
    private suspend fun readMovieProhibit(s: PtpSession): Long? {
        // descriptor first: it carries the body's own data type and (now correctly parsed) value
        val desc = runCatching { s.getDevicePropDesc(Ptp.PROP_NIKON_MOVIE_PROHIBIT) }.getOrNull()
        if (desc != null && desc.dataType != 0) {
            (desc.currentValue as? Number)?.let { return it.toLong() }
        }
        val direct = runCatching { s.getDevicePropValue(Ptp.PROP_NIKON_MOVIE_PROHIBIT, Ptp.DT_UINT32) }.getOrNull()
        return (direct as? Number)?.toLong()
    }

    // ------------------------------------------------------------------ phone-clock capture times

    private val captureTimesPrefs by lazy {
        appContext.getSharedPreferences("capture_times", android.content.Context.MODE_PRIVATE)
    }

    private fun phoneStamp(at: Long = System.currentTimeMillis()): String =
        java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss", java.util.Locale.US).format(java.util.Date(at))

    /** Remembers the phone time for a shot (used whenever the body gives no usable date). */
    private fun recordCaptureTime(obj: CameraObject, at: Long = System.currentTimeMillis()): CameraObject {
        val base = obj.filename.substringBeforeLast('.').lowercase()
        if (base.isNotBlank()) runCatching { captureTimesPrefs.edit().putLong(base, at).apply() }
        val stamp = phoneStamp(at)
        log("记录手机拍摄时间：${obj.filename} → ${PhotoDates.pretty(stamp)}")
        return obj.copy(captureDate = stamp, modDate = stamp)
    }

    /** Stamps an object with the remembered phone time when the PTP dates are unusable. */
    private fun applyStoredCaptureTime(obj: CameraObject): CameraObject {
        if (PhotoDates.day(obj.dateRaw) != null) return obj
        val base = obj.filename.substringBeforeLast('.').lowercase()
        val at = runCatching { captureTimesPrefs.getLong(base, 0L) }.getOrDefault(0L)
        if (at <= 0L) return obj
        val stamp = phoneStamp(at)
        return obj.copy(captureDate = stamp, modDate = stamp)
    }

    private fun writePropNumber(s: PtpSession, code: Int, value: Int, dataType: Int): Int {
        val r = runCatching { s.setDevicePropValue(code, dataType, value) }.getOrNull()
        return r?.code ?: -1
    }

    private fun restoreAppMode(s: PtpSession) {
        val prev = recordPrevAppMode ?: return
        recordPrevAppMode = null
        runCatching { s.setDevicePropValue(Ptp.PROP_NIKON_APPLICATION_MODE, Ptp.DT_UINT8, prev) }
    }

    // ------------------------------------------------------------------ remote shutter

    val supportsCapture: Boolean
        get() {
            val ops = _deviceInfo.value?.operations ?: return false
            return ops.isEmpty() || ops.contains(Ptp.OP_INITIATE_CAPTURE)
        }

    fun capture() {
        if (captureBusy) return
        appScope.launch {
            if (demoMode) {
                runDemoCapture()
                return@launch
            }
            val s = session ?: return@launch
            if (_connection.value !is ConnectionState.Connected) return@launch
            captureBusy = true
            _capture.value = CaptureState.Busy
            try {
                val before = withContext(Dispatchers.IO) { s.getObjectHandles(storageId).toSet() }
                val accepted = releaseShutter(s)
                if (!accepted) {
                    _capture.value = CaptureState.Error("相机未接受快门指令（可能当前模式或固件不支持 USB 释放）")
                    return@launch
                }
                val deadline = System.currentTimeMillis() + 25_000
                var found: CameraObject? = null
                var lastErr: String? = null
                var useEvents = true
                var eventHandle: Int? = null
                while (System.currentTimeMillis() < deadline) {
                    delay(300)
                    // 1) Nikon event queue: new object handles are reported here and often do NOT appear
                    //    in GetObjectHandles for SDRAM-shot images.
                    if (useEvents) {
                        val events = runCatching { withContext(Dispatchers.IO) { s.getNikonEvents() } }.getOrNull()
                        if (events == null) {
                            useEvents = false
                        } else {
                            val ev = events.firstOrNull { (code, param) ->
                                (code == Ptp.EVENT_OBJECT_ADDED || code == Ptp.EVENT_OBJECT_ADDED_ALT || code == Ptp.EVENT_OBJECT_ADDED_SDRAM) &&
                                    param != 0 && param !in before
                            }
                            if (ev != null) eventHandle = ev.second
                        }
                    }
                    // 2) handle list diff: some bodies append the new capture to the card listing
                    var handle = eventHandle
                    if (handle == null) {
                        val handles = try {
                            withContext(Dispatchers.IO) { s.getObjectHandles(storageId) }
                        } catch (e: Exception) {
                            lastErr = e.message
                            null
                        }
                        handle = handles?.firstOrNull { it !in before }
                    }
                    if (handle != null) {
                        val oi = runCatching { withContext(Dispatchers.IO) { s.getObjectInfo(handle) } }.getOrNull()
                        // the object entry appears before the camera finishes naming it: wait for
                        // a real filename instead of inserting a placeholder "IMG_<handle>" copy
                        if (oi != null && oi.filename.isNotBlank()) {
                            val raw = oi.toCameraObject()
                            if (raw != null) {
                                delay(250) // let the camera finish flushing the file
                                // the body's PTP date is unusable for grouping on some firmware:
                                // always remember the phone clock for shots taken from the app
                                val obj = recordCaptureTime(raw)
                                found = obj
                                markHandleKnown(obj.handle)
                                _objects.value = (listOf(obj) + _objects.value.filter { it.handle != obj.handle })
                                if (_catalog.value is CatalogState.Loaded) {
                                    _catalog.value = CatalogState.Loaded(_objects.value.size)
                                }
                                break
                            }
                        }
                    }
                }
                val obj = found
                if (obj == null) {
                    _capture.value = CaptureState.Error(lastErr ?: "未检测到新照片（相机可能仍在写入存储卡，稍后可在图库刷新）")
                    return@launch
                }
                _capture.value = CaptureState.Captured(obj.handle, obj.filename)
                log("拍摄完成：${obj.filename} #${obj.handle} (${Fmt.bytes(obj.size)})")
                if (_autoSave.value) {
                    enqueueTransfer(listOf(obj))
                }
            } catch (e: Exception) {
                log("拍摄失败：${e.message}")
                _capture.value = CaptureState.Error(e.message ?: "拍摄失败")
            } finally {
                captureBusy = false
                runCatching { _storage.value = s.getStorageInfo(storageId) }
                // the new file may show up in GetObjectHandles slightly after the shutter returns
                appScope.launch {
                    delay(600)
                    requestCatalogRefresh(quiet = true)
                }
            }
        }
    }

    /**
     * Nikon bodies expose shutter release through vendor opcodes (0x9207 / 0x90C0) rather than
     * standard InitiateCapture. Try them in order of preference and fall back to PTP 0x100E.
     */
    private fun releaseShutter(s: PtpSession): Boolean {
        val attempts = listOf(
            Triple(Ptp.OP_NIKON_CAPTURE_REC_IN_MEDIA, intArrayOf(Ptp.NIKON_AF_NONE, Ptp.NIKON_MEDIA_CARD), "0x9207 不AF/存卡"),
            Triple(Ptp.OP_NIKON_CAPTURE_REC_IN_MEDIA, intArrayOf(Ptp.NIKON_AF_FIRST, Ptp.NIKON_MEDIA_CARD), "0x9207 先AF/存卡"),
            Triple(Ptp.OP_NIKON_CAPTURE_REC_IN_MEDIA, intArrayOf(Ptp.NIKON_AF_NONE, Ptp.NIKON_MEDIA_CARD, 0), "0x9207 三参数"),
            Triple(Ptp.OP_NIKON_CAPTURE_IN_SDRAM, intArrayOf(Ptp.NIKON_AF_NONE), "0x90C0"),
            Triple(Ptp.OP_INITIATE_CAPTURE, intArrayOf(0, 0), "PTP 0x100E")
        )
        for ((op, params, label) in attempts) {
            val r = try {
                s.runOperation(op, params, 20000)
            } catch (e: Exception) {
                log("快门 $label → 异常 ${e.message}")
                continue
            }
            log("快门 $label → ${Ptp.responseName(r.code)}")
            if (r.code == Ptp.RC_OK) return true
        }
        return false
    }

    fun dismissCaptureStatus() {
        if (_capture.value !is CaptureState.Busy) _capture.value = CaptureState.Idle
    }

    fun setAutoSave(enabled: Boolean) {
        _autoSave.value = enabled
        prefs.edit().putBoolean("auto_save", enabled).apply()
    }

    // ------------------------------------------------------------------ demo mode (debug builds only)

    /**
     * Simulated camera for emulators / UI testing. Only callable from debug builds (the button is
     * hidden in release). It never touches USB; thumbnails/previews are generated JPEGs placed in the
     * normal cache folders, transfers go through MediaStore and capture fabricates a new frame.
     */
    fun enterDemoMode() {
        if (!BuildConfig.DEBUG) return
        appScope.launch {
            stopLiveView()
            cleanupPtp()
            _recording.value = RecordingState()
            demoMode = true
            manualDisconnect = false
            val objs = prepDemoMedia()
            resetLensTracking()
            demoLensIndex = 0
            val demoSpec = LensCatalog.zoom
            lensSpec = demoSpec
            lensGen = 1
            _lens.value = LensState(
                focalLengthMm = 70.0,
                fNumber = 4.5,
                exposureTimeSec = 0.004,
                iso = 400,
                exposureBiasEv = 0.0,
                exposureProgram = 3,
                battery = 86,
                flashMode = DEMO_FLASH_MODE,
                lensSpec = demoSpec,
                lensGeneration = lensGen
            )
            settingDescs.clear()
            demoSettings = buildDemoSettings()
            _cameraSettings.value = demoSettings
            _storage.value = PtpStorageInfo(1, 32L shl 30, 12_884_901_888L, 1240, "SD 卡")
            _deviceInfo.value = PtpDeviceInfo("Nikon", "Nikon D7100 (演示)", "1.00", "DEMO", emptySet(), emptySet())
            _objects.value = objs
            _catalog.value = CatalogState.Loaded(objs.size)
            _capture.value = CaptureState.Idle
            log("演示模式：模拟相机已连接（不访问 USB）")
            _connection.value = ConnectionState.Connected("Nikon D7100 (演示)", "Nikon", "DEMO")
            // warm the synthetic demo clips in the background so the viewer opens instantly
            appScope.launch(Dispatchers.IO) {
                objs.filter { it.kind == ObjectKind.VIDEO }.forEach { v -> runCatching { loadVideoFile(v) {} } }
            }
        }
    }

    /** Debug-only: cycles 18-140 → 50mm f/1.8 → unrecognised (bare body) → 18-140 ... */
    fun demoCycleLens() {
        if (!demoMode || !BuildConfig.DEBUG) return
        demoLensIndex = (demoLensIndex + 1) % 3
        lensGen += 1
        lensViolations = 0
        when (demoLensIndex) {
            0 -> {
                val spec = LensCatalog.zoom
                lensSpec = spec
                _lens.value = _lens.value.copy(
                    focalLengthMm = 70.0, fNumber = 4.5, lensSpec = spec, lensGeneration = lensGen
                )
                log("演示：更换镜头 → ${spec.name}")
            }
            1 -> {
                val spec = LensCatalog.prime
                lensSpec = spec
                _lens.value = _lens.value.copy(
                    focalLengthMm = 50.0, fNumber = 1.8, lensSpec = spec, lensGeneration = lensGen
                )
                log("演示：更换镜头 → ${spec.name}")
            }
            else -> {
                lensSpec = null
                _lens.value = _lens.value.copy(
                    focalLengthMm = null, fNumber = null, lensSpec = null, lensGeneration = lensGen
                )
                log("演示：未识别到镜头，仅显示机身")
            }
        }
    }

    private fun prepDemoMedia(): List<CameraObject> {
        thumbDir.mkdirs()
        previewDir.mkdirs()
        exifMemory.evictAll()
        // 33 shots (DSC_4800 .. DSC_4832) so the library has more than one page of 18 to page through:
        // every 7th shot is a JPG+NEF pair, a few are movies, the rest are JPG only.
        val movies = setOf(4828, 4816, 4804)
        val names = ArrayList<String>()
        var n = 4832
        while (n >= 4800) {
            when {
                n in movies -> names.add("DSC_$n.MOV")
                n % 7 == 0 -> { names.add("DSC_$n.JPG"); names.add("DSC_$n.NEF") }
                else -> names.add("DSC_$n.JPG")
            }
            n--
        }
        val objs = ArrayList<CameraObject>(names.size)
        names.forEachIndexed { i, name ->
            val handle = 140 - i
            val kind = kindFromFilename(name)
            val w = 1600
            val h = if (kind == ObjectKind.VIDEO) 900 else 1067
            // synthetic shots carry a real EXIF block so the viewer's flash / exposure details have data
            val bytes = if (kind == ObjectKind.VIDEO) makeDemoJpeg(i, w, h)
            else ExifLite.inject(makeDemoJpeg(i, w, h), demoPhoto(i))
            runCatching {
                disk(thumbDir, "$handle.jpg").writeBytes(bytes)
                disk(previewDir, "$handle.bin").writeBytes(bytes)
            }
            val base = name.substring(4, 8).toIntOrNull() ?: 4800
            // spread the demo shots over several days and months so the date/month sections,
            // incremental refresh and "newest first" ordering can all be exercised
            val (day, minute) = when {
                base >= 4814 -> "20261230" to (41 + (base - 4814)).coerceAtMost(59)   // 19 shots
                base >= 4808 -> "20261229" to (30 + (base - 4808))                    // 6 shots
                base >= 4804 -> "20261115" to (30 + (base - 4804))                    // 4 shots
                base >= 4802 -> "20261003" to (15 + (base - 4802))                    // 2 shots
                else -> "20250818" to (20 + (base - 4800))                            // 2 shots
            }
            objs.add(
                CameraObject(
                    handle = handle,
                    filename = name,
                    formatCode = if (kind == ObjectKind.JPEG) 0x3801 else 0,
                    size = when (kind) {
                        ObjectKind.JPEG -> 6_800_000L + i * 37_000L
                        ObjectKind.RAW -> 24_500_000L + i * 91_000L
                        else -> 48_000_000L
                    },
                    width = if (kind == ObjectKind.VIDEO) 1920 else 6000,
                    height = if (kind == ObjectKind.VIDEO) 1080 else 4000,
                    captureDate = "${day}T09${minute.toString().padStart(2, '0')}15",
                    kind = kind
                )
            )
        }
        return objs
    }

    private fun makeDemoJpeg(index: Int, w: Int, h: Int): ByteArray {
        val tops = intArrayOf(
            0xFF0A84FF.toInt(), 0xFFFF9F0A.toInt(), 0xFF5E5CE6.toInt(), 0xFF1D1D1F.toInt(),
            0xFFFFD60A.toInt(), 0xFF30B0C7.toInt(), 0xFFFF375F.toInt(), 0xFF34C759.toInt()
        )
        val bottoms = intArrayOf(
            0xFF30D158.toInt(), 0xFFFF375F.toInt(), 0xFF64D2FF.toInt(), 0xFF48484A.toInt(),
            0xFFFF9F0A.toInt(), 0xFF5E5CE6.toInt(), 0xFF5E5CE6.toInt(), 0xFF0071E3.toInt()
        )
        val i = ((index % tops.size) + tops.size) % tops.size
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            tops[i], bottoms[i], Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = Color.argb(46, 255, 255, 255)
        canvas.drawCircle(w * 0.74f, h * 0.32f, w * 0.20f, p)
        p.color = Color.argb(30, 0, 0, 0)
        canvas.drawCircle(w * 0.22f, h * 0.82f, w * 0.30f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = w * 0.008f
        p.color = Color.argb(170, 255, 255, 255)
        canvas.drawCircle(w * 0.74f, h * 0.32f, w * 0.11f, p)
        p.style = Paint.Style.FILL
        p.color = Color.argb(235, 255, 255, 255)
        canvas.drawCircle(w * 0.74f, h * 0.32f, w * 0.028f, p)
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 86, out)
        bmp.recycle()
        return out.toByteArray()
    }

    /** Synthetic EXIF for demo shot [index]: plausible exposure values and a rotating flash result. */
    private fun demoPhoto(index: Int): ExifLite.Photo {
        val k = ((index % 12) + 12) % 12
        val focal = doubleArrayOf(18.0, 24.0, 35.0, 50.0, 70.0, 105.0, 140.0)
        val aperture = doubleArrayOf(3.5, 4.0, 4.5, 5.0, 5.0, 5.6, 5.6)
        val shutter = doubleArrayOf(1.0 / 500, 1.0 / 250, 1.0 / 125, 1.0 / 60, 1.0 / 1000, 1.0 / 320, 1.0 / 160)
        val iso = intArrayOf(200, 400, 800, 400, 100, 1600, 3200)
        val ev = doubleArrayOf(0.0, -0.3, 0.3, 0.0, -0.7, 0.7, 0.0)
        // 0x000F 已闪光·强制闪光·回光已检测 | 0x0010 未闪光·强制关闭 | 0x005F 已闪光·自动·红眼·回光已检测
        // 0x0018 未闪光·自动 | 0x0041 已闪光·红眼 | 0x0009 已闪光·强制闪光
        val flash = intArrayOf(0x000F, 0x0010, 0x005F, 0x0018, 0x0041, 0x0009)
        return ExifLite.Photo(
            flash = ExifLite.decodeFlash(flash[k % flash.size]),
            lensModel = LensCatalog.zoom.name,
            focalLengthMm = focal[k % focal.size],
            fNumber = aperture[k % aperture.size],
            exposureTimeSec = shutter[k % shutter.size],
            iso = iso[k % iso.size],
            exposureBiasEv = ev[k % ev.size]
        )
    }

    private suspend fun runDemoCapture() {
        captureBusy = true
        _capture.value = CaptureState.Busy
        try {
            delay(850)
            val handle = ++demoHandleSeq
            val bytes = ExifLite.inject(makeDemoJpeg(handle, 1600, 1067), demoPhoto(handle))
            thumbDir.mkdirs()
            previewDir.mkdirs()
            runCatching {
                disk(previewDir, "$handle.bin").writeBytes(bytes)
                disk(thumbDir, "$handle.jpg").writeBytes(bytes)
            }
            val name = "DSC_${4900 + (handle % 100)}.JPG"
            val obj = CameraObject(
                handle = handle,
                filename = name,
                formatCode = 0x3801,
                size = 7_100_000L + (handle % 50) * 1000L,
                width = 6000,
                height = 4000,
                captureDate = "20261230T0945${(handle % 60).toString().padStart(2, '0')}",
                kind = ObjectKind.JPEG
            )
            _objects.value = listOf(obj) + _objects.value
            _catalog.value = CatalogState.Loaded(_objects.value.size)
            _capture.value = CaptureState.Captured(obj.handle, obj.filename)
            log("演示：已拍摄 ${obj.filename}")
            if (_autoSave.value) enqueueTransfer(listOf(obj))
        } catch (e: Exception) {
            _capture.value = CaptureState.Error(e.message ?: "拍摄失败")
        } finally {
            captureBusy = false
        }
    }

    private suspend fun processDemoTransfer(handle: Int, item: TransferItem) {
        updateTransfer(handle) {
            it.copy(state = TransferState.RUNNING, startedAt = System.currentTimeMillis(), error = null, speedBps = 0)
        }
        transferRunning = true
        cancelCurrent = false
        try {
            val bytes = runCatching { disk(previewDir, "$handle.bin").readBytes() }.getOrNull()
            val total = (bytes?.size?.toLong() ?: item.total).coerceAtLeast(1024L)
            var tgt: MediaSaver.Target? = null
            if (bytes != null && item.kind != ObjectKind.VIDEO) {
                val obj = CameraObject(handle, item.filename, 0, bytes.size.toLong(), 0, 0, "", item.kind)
                tgt = runCatching { MediaSaver.create(appContext, obj) }.getOrNull()
            }
            val steps = 22
            for (i in 1..steps) {
                delay(75)
                if (cancelCurrent) {
                    tgt?.let { MediaSaver.delete(appContext, it) }
                    updateTransfer(handle) { it.copy(state = TransferState.CANCELLED, error = "已取消", speedBps = 0) }
                    return
                }
                val done = total * i / steps
                val speed = 36L * 1024 * 1024 + i.toLong() * 173_000L
                updateTransfer(handle) { it.copy(transferred = done, total = total, speedBps = speed) }
            }
            if (tgt != null && bytes != null) {
                tgt.stream.write(bytes)
                MediaSaver.finalize(appContext, tgt)
                recordSaved(total)
            }
            updateTransfer(handle) {
                it.copy(
                    state = TransferState.DONE,
                    transferred = total,
                    total = total,
                    speedBps = 0,
                    savedName = tgt?.displayName,
                    savedLocation = tgt?.relativePath ?: "演示模式（未写入文件）"
                )
            }
            log("演示：${item.filename} 传输完成")
        } catch (e: Exception) {
            updateTransfer(handle) { it.copy(state = TransferState.FAILED, error = e.message ?: "传输失败", speedBps = 0) }
        } finally {
            transferRunning = false
            cancelCurrent = false
        }
    }

    // ------------------------------------------------------------------ logging

    private fun log(msg: String) {
        val full = "$msg | ${stateSnapshot()}"
        Log.d(TAG, full)
        val line = "${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())}  $full"
        synchronized(logLock) {
            _logs.value = (_logs.value + line).takeLast(400)
        }
    }

    /**
     * One-line snapshot of everything useful for diagnosing a bug after the fact: app version,
     * connection / session, lens exposure values, flash mode, battery, live view / recording /
     * capture / transfer / IO flags, catalog state and storage. Appended to every log line.
     */
    private fun stateSnapshot(): String = runCatching {
        val l = _lens.value
        val conn = when (val c = _connection.value) {
            is ConnectionState.Connected -> "已连接(${c.model})"
            is ConnectionState.Connecting -> "连接中"
            is ConnectionState.Failed -> "失败(${c.message})"
            else -> "未连接"
        }
        val cap = when (val c = _capture.value) {
            is CaptureState.Captured -> "已拍(${c.filename})"
            is CaptureState.Error -> "错误(${c.message.take(24)})"
            is CaptureState.Busy -> "拍摄中"
            else -> "空闲"
        }
        val live = _liveView.value
        val rec = _recording.value
        val x = _transfers.value
        val cat = when (val c = _catalog.value) {
            is CatalogState.Loading -> "读取中${c.done}/${c.total}"
            is CatalogState.Loaded -> "已读${c.count}"
            is CatalogState.Error -> "失败"
            else -> "空闲"
        }
        buildString {
            append("v").append(BuildConfig.VERSION_NAME)
            append(" conn=").append(conn)
            append(" demo=").append(if (demoMode) 1 else 0)
            append(" sess=").append(if (session?.sessionOpen == true) 1 else 0)
            append(" props=").append(propTypes.size)
            append(" poll=").append(if (homePollActive) 1 else 0)
            append(" gl=").append(GlDiag.describe())
            append(" lens=").append(l.focalText ?: "-").append("mm/")
                .append(l.apertureText ?: "-").append("/")
                .append(l.shutterText ?: "-").append("/ISO")
                .append(l.iso?.toString() ?: "-").append("/")
                .append(l.biasText ?: "-").append("/bat")
                .append(l.battery?.let { "$it%" } ?: "-").append("/")
                .append(l.flashModeText ?: "-")
            append(" live=").append(live.phase).append(if (liveViewActive) "(on)" else "")
            if (liveViewActive) append(" fps=").append(String.format(java.util.Locale.US, "%.0f", live.fps))
            append(" rec=").append(if (rec.active) "1" else "0")
            append(" cap=").append(cap)
            append(" xfer=q").append(x.count { it.state == TransferState.QUEUED })
                .append("/r").append(x.count { it.state == TransferState.RUNNING })
                .append("/d").append(x.count { it.state == TransferState.DONE })
                .append("/f").append(x.count { it.state == TransferState.FAILED })
            append(" io=").append(if (transferRunning) "T" else "-")
                .append(if (previewRunning) "P" else "-")
                .append(if (captureBusy) "C" else "-")
            append(" cat=").append(cat)
            append(" objs=").append(_objects.value.size)
            _storage.value?.let { st ->
                append(" sd=").append(st.description.ifBlank { "?" }).append(" free=").append(Fmt.bytes(st.freeSpace))
            }
        }
    }.getOrElse { "ctx-err:${it.message ?: "?"}" }

    /** Public hook so UI layers can record user actions in the same in-app operation log. */
    fun note(action: String) = log(action)

    /**
     * NOTE: declared at the very end of the class body on purpose. Kotlin runs property initializers
     * and `init` blocks in textual order, so starting the workers from here guarantees every channel,
     * cache and flow declared above is already constructed.
     */
    init {
        log("Tether 启动，等待相机连接")
        registerReceivers()
        refreshDeviceInternal()
        appScope.launch { lensPollLoop() }
        appScope.launch { thumbWorker() }
        appScope.launch { transferWorker() }
    }

    companion object {
        const val TAG = "Tether"
        const val ACTION_USB_PERMISSION = "com.tether.d7100.USB_PERMISSION"
        private const val KEY_LAST_LENS = "last_lens_id"
        private const val KEY_SAVE_MODE = "save_mode"
        private const val KEY_SAVED_FILES = "saved_total_files"
        private const val KEY_SAVED_BYTES = "saved_total_bytes"
        private const val DEMO_FLASH_MODE = 0x8001 // PTP FlashMode: fill flash
        private const val THUMB_CACHE_BYTES = 24 * 1024 * 1024
        private const val PREVIEW_CACHE_BYTES = 64 * 1024 * 1024
        /** Upper bound for the preview cache dir (originals viewed + large thumbs), evicted oldest-first. */
        private const val PREVIEW_DISK_BYTES = 700L * 1024 * 1024
        /** Longest edge used when decoding an original for the viewer (6000 px in -> 3000 px out). */
        private const val FULL_MAX_DIM = 3200

        /** Standard PTP properties polled for the live lens panel. Unsupported ones are dropped at connect time. */
        private val LENS_PROPS = intArrayOf(
            Ptp.PROP_FOCAL_LENGTH,
            Ptp.PROP_FNUMBER,
            Ptp.PROP_EXPOSURE_TIME,
            Ptp.PROP_EXPOSURE_INDEX,
            Ptp.PROP_EXPOSURE_BIAS,
            Ptp.PROP_EXPOSURE_PROGRAM,
            Ptp.PROP_METERING_MODE,
            Ptp.PROP_FOCUS_MODE,
            Ptp.PROP_BATTERY_LEVEL,
            Ptp.PROP_FLASH_MODE
        )
    }
}

private fun friendlyTransferError(e: Throwable?): String {
    val m = e?.message ?: return "传输失败，请重试"
    return when {
        "USB 写入失败" in m || "USB 读取" in m ->
            "相机没有响应（USB 超时），已自动恢复并重试仍失败，可点重试"
        "传输未正常结束" in m -> "相机中断了传输，可点重试"
        "读取文件失败" in m -> "相机拒绝读取这个文件，可点重试"
        else -> m.ifBlank { "传输失败，请重试" }
    }
}

private fun movieProhibitText(bits: Long): String {
    val reasons = ArrayList<String>()
    if (bits and (1L shl 0) != 0L) reasons.add("未插入存储卡")
    if (bits and (1L shl 1) != 0L) reasons.add("存储卡错误")
    if (bits and (1L shl 2) != 0L) reasons.add("存储卡未格式化")
    if (bits and (1L shl 3) != 0L) reasons.add("存储卡已满")
    if (bits and (1L shl 10) != 0L) reasons.add("已经在录像")
    if (bits and (1L shl 11) != 0L) reasons.add("存储卡写保护")
    if (bits and (1L shl 12) != 0L) reasons.add("请退出取景放大")
    if (bits and (1L shl 13) != 0L) reasons.add("请把机身取景拨杆拨到视频档")
    if (bits and (1L shl 14) != 0L) reasons.add("机身未进入应用控制模式")
    return if (reasons.isEmpty()) "当前状态不允许录像（0x%08X）".format(bits)
    else "无法录像：" + reasons.joinToString("、")
}

private fun recordErrorText(code: Int, starting: Boolean): String {
    val act = if (starting) "开始录像" else "停止录像"
    return when (code) {
        Ptp.RC_ACCESS_DENIED -> "$act 被机身拒绝：请把机身取景拨杆拨到视频档并确认拨盘在摄像模式"
        Ptp.RC_NIKON_INVALID_STATUS ->
            if (starting) "当前机身状态不能录像：请把取景拨杆拨到视频（摄像机）位置，并退出放大取景"
            else "当前机身状态不能停止录像，请稍后再试"
        Ptp.RC_NIKON_HARDWARE_ERROR -> "相机报告硬件错误，无法$act"
        Ptp.RC_DEVICE_BUSY -> "相机忙，请稍后再试"
        Ptp.RC_OPERATION_NOT_SUPPORTED, Ptp.RC_PARAMETER_NOT_SUPPORTED ->
            "该机身不支持通过 USB 控制录像"
        -1 -> "相机没有回应录像请求"
        else -> "$act 失败：${Ptp.responseName(code)}"
    }
}

private fun liveViewStartFailure(code: Int): Pair<String, String?> = when (code) {
    Ptp.RC_NIKON_INVALID_STATUS, Ptp.RC_NIKON_CHANGE_CAMERA_MODE_FAILED ->
        "相机当前不允许实时取景" to "请退出回放/菜单，把模式拨盘拨到 P/A/S/M，并半按机身快门唤醒相机后再试"
    Ptp.RC_OPERATION_NOT_SUPPORTED, Ptp.RC_PARAMETER_NOT_SUPPORTED ->
        "该机身未提供实时取景命令" to ("响应 0x%04X".format(code))
    Ptp.RC_ACCESS_DENIED ->
        "相机拒绝了实时取景请求" to "请确认相机没有停在回放界面，也没有被其他程序占用"
    Ptp.RC_DEVICE_BUSY ->
        "相机忙，请稍后再试" to ("响应 0x%04X".format(code))
    Ptp.RC_NIKON_HARDWARE_ERROR ->
        "相机报告了硬件错误" to "响应 0xA001（请检查存储卡与电池）"
    else -> "实时取景启动失败" to ("响应 0x%04X %s".format(code, Ptp.responseName(code)))
}

private enum class SettingFormat { APERTURE, SHUTTER, ISO, BIAS, METERING, FOCUS_MODE, PROGRAM }

private data class SettingDef(val code: Int, val label: String, val format: SettingFormat)

private val SETTING_DEFS = listOf(
    SettingDef(Ptp.PROP_FNUMBER, "光圈", SettingFormat.APERTURE),
    SettingDef(Ptp.PROP_EXPOSURE_TIME, "快门", SettingFormat.SHUTTER),
    SettingDef(Ptp.PROP_EXPOSURE_INDEX, "ISO", SettingFormat.ISO),
    SettingDef(Ptp.PROP_EXPOSURE_BIAS, "曝光补偿", SettingFormat.BIAS),
    SettingDef(Ptp.PROP_EXPOSURE_PROGRAM, "曝光模式", SettingFormat.PROGRAM),
    SettingDef(Ptp.PROP_METERING_MODE, "测光模式", SettingFormat.METERING),
    SettingDef(Ptp.PROP_FOCUS_MODE, "对焦模式", SettingFormat.FOCUS_MODE)
)

private fun formatSettingValue(format: SettingFormat, v: Any?): String {
    val n = (v as? Number)?.toLong() ?: return v?.toString() ?: "—"
    return when (format) {
        SettingFormat.APERTURE -> "f/" + Fmt.trimNumber(n / 100.0, 1)
        SettingFormat.SHUTTER -> Fmt.shutter(n / 10000.0)
        SettingFormat.ISO -> "ISO $n"
        SettingFormat.BIAS -> {
            val ev = n / 1000.0
            if (ev > 0) String.format(java.util.Locale.US, "+%.1f EV", ev)
            else String.format(java.util.Locale.US, "%.1f EV", ev)
        }
        SettingFormat.PROGRAM -> when (n.toInt()) {
            1 -> "M 手动"
            2 -> "P 程序自动"
            3 -> "A 光圈优先"
            4 -> "S 快门优先"
            else -> "其他模式"
        }
        SettingFormat.METERING -> when (n.toInt()) {
            0x0001 -> "平均测光"
            0x0002 -> "中央重点测光"
            0x0003 -> "多点测光"
            0x0004 -> "点测光"
            0x0005 -> "局部测光"
            else -> "其他测光"
        }
        SettingFormat.FOCUS_MODE -> when (n.toInt()) {
            0x0001 -> "MF 手动对焦"
            0x0002 -> "AF 自动对焦"
            0x8010 -> "AF-S 单次伺服"
            0x8011 -> "AF-C 连续伺服"
            0x8012 -> "AF-A 自动切换"
            0x8013 -> "AF-F 全时伺服"
            else -> "其他对焦"
        }
    }
}

private fun sameNumber(a: Any?, b: Any?): Boolean {
    if (a == null || b == null) return a == b
    val x = a as? Number ?: return a == b
    val y = b as? Number ?: return false
    return Math.abs(x.toDouble() - y.toDouble()) < 1e-6
}

/** Standard photographic values (raw PTP units) shown when a range-typed property is listed. */
private fun standardSeries(format: SettingFormat): List<Int> = when (format) {
    SettingFormat.ISO -> listOf(
        50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600,
        2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800, 16000, 25600
    )
    SettingFormat.APERTURE -> listOf(
        120, 140, 160, 180, 200, 220, 250, 280, 320, 350, 400, 450, 500, 560, 630, 710,
        800, 900, 1000, 1100, 1300, 1400, 1600, 1800, 2000, 2200, 2500, 2900, 3200
    )
    SettingFormat.SHUTTER -> listOf(
        1, 2, 3, 4, 5, 6, 8, 10, 13, 16, 20, 25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320,
        400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000,
        13000, 16000, 20000, 25000, 32000, 40000, 50000, 64000, 80000, 100000, 130000, 160000,
        200000, 250000, 320000
    )
    SettingFormat.PROGRAM -> listOf(1, 2, 3, 4)
    else -> emptyList()
}

/** PTP range values are Minimum + n*Step; make sure a candidate sits on that lattice. */
private fun onLattice(v: Double, range: SettingRange): Boolean {
    if (range.step <= 0.0) return true
    val ratio = (v - range.min) / range.step
    return Math.abs(ratio - Math.round(ratio)) < 0.02
}

private fun latticeValue(range: SettingRange, k: Int): Int =
    Math.round(range.min + k * range.step).toInt()

private fun PtpPropDesc.toSetting(def: SettingDef): CameraSetting {
    val cur = currentValue
    val enumList = enumValues?.filterNotNull()
    val range = if (enumList.isNullOrEmpty() && formFlag == 1) {
        val mn = (minValue as? Number)?.toDouble()
        val mx = (maxValue as? Number)?.toDouble()
        val st = (stepValue as? Number)?.toDouble()
        if (mn != null && mx != null && mx > mn) {
            SettingRange(mn, mx, if (st == null || st <= 0.0) 1.0 else st)
        } else null
    } else null

    val rawValues: List<Any> = when {
        !enumList.isNullOrEmpty() -> enumList.toList()
        range != null -> {
            val count = (Math.floor((range.max - range.min) / range.step + 1e-9).toInt() + 1)
                .coerceAtLeast(0)
            val series = standardSeries(def.format)
                .filter { it >= range.min - 1e-6 && it <= range.max + 1e-6 && onLattice(it.toDouble(), range) }
                .map { it as Any }
            val list: List<Any> = when {
                def.format == SettingFormat.BIAS || series.isEmpty() -> when {
                    count in 1..300 -> (0 until count).map { latticeValue(range, it) as Any }
                    count > 300 -> (0 until 60).map { i ->
                        latticeValue(range, (i.toLong() * (count - 1) / 59).toInt()) as Any
                    }
                    else -> emptyList()
                }
                else -> series
            }
            // always include the current value so the selected row is shown even off-series
            if (cur != null && list.none { sameNumber(it, cur) }) {
                (list + cur).sortedBy { (it as? Number)?.toDouble() ?: 0.0 }
            } else list
        }
        else -> {
            // descriptor carried no form at all (some bodies): fall back to the standard
            // photographic ladder so the parameter boxes still offer choices
            val series = standardSeries(def.format)
            if (series.isEmpty()) emptyList()
            else {
                val list = series.map { it as Any }.toMutableList()
                if (cur != null && list.none { sameNumber(it, cur) }) list.add(cur)
                list.sortedBy { (it as? Number)?.toDouble() ?: 0.0 }
            }
        }
    }

    val opts = rawValues.map { v ->
        SettingOption(value = v, label = formatSettingValue(def.format, v), selected = sameNumber(v, cur))
    }
    // Nikon marks most exposure properties "get only" in the descriptor even though the body
    // accepts writes (and refuses with an access/status error when it really doesn't), so the
    // boxes must stay adjustable; the actual SetDevicePropValue result decides what is possible
    val editable = cur != null && opts.size > 1
    val stepEditable = cur != null && range != null
    return CameraSetting(
        code = def.code,
        label = def.label,
        valueText = formatSettingValue(def.format, cur),
        rawValue = cur,
        options = opts,
        editable = editable || stepEditable,
        range = range
    )
}
