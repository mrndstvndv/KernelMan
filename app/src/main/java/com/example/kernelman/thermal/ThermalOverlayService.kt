package com.example.kernelman.thermal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.kernelman.R
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class ThermalOverlayService : Service(), LifecycleOwner, SavedStateRegistryOwner {
  private val savedStateRegistryController = SavedStateRegistryController.create(this)
  private val lifecycleRegistry = LifecycleRegistry(this)

  override val lifecycle: Lifecycle
    get() = lifecycleRegistry

  override val savedStateRegistry: SavedStateRegistry
    get() = savedStateRegistryController.savedStateRegistry

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var pollingJob: Job? = null

  private lateinit var windowManager: WindowManager
  private lateinit var floatingView: View
  private lateinit var overlayLayoutParams: WindowManager.LayoutParams

  private val overlayState = MutableStateFlow(OverlayUiState())
  private var screenInteractive = true
  private var previousCpuCounters: CpuStatCounters? = null
  private var cachedOverlayPaths: OverlaySysfsPaths? = null

  private val screenReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
          Intent.ACTION_SCREEN_OFF -> {
            screenInteractive = false
            stopPolling()
          }
          Intent.ACTION_SCREEN_ON -> {
            screenInteractive = true
            startPolling()
          }
        }
      }
    }

  override fun onCreate() {
    super.onCreate()
    mutableIsRunning.value = true
    OverlayTileService.requestListeningState(applicationContext)

    startAsForeground()

    savedStateRegistryController.performAttach()
    savedStateRegistryController.performRestore(null)
    lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

    windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    screenInteractive = isDeviceScreenInteractive()

    val overlayType =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
      } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
      }

    val topOffset = resolveStatusBarHeight() + 8
    overlayLayoutParams =
      WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        overlayType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
          WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 16
        y = topOffset
      }

    var dragAccumX = overlayLayoutParams.x.toFloat()
    var dragAccumY = overlayLayoutParams.y.toFloat()

    floatingView =
      ComposeView(this).apply {
        setViewTreeLifecycleOwner(this@ThermalOverlayService)
        setViewTreeSavedStateRegistryOwner(this@ThermalOverlayService)
        setContent {
          val uiState by overlayState.collectAsStateWithLifecycle()
          ThermalOverlayPill(
            state = uiState,
            modifier =
              Modifier.pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                  change.consume()
                  dragAccumX += dragAmount.x
                  dragAccumY += dragAmount.y
                  overlayLayoutParams.x = dragAccumX.roundToInt()
                  overlayLayoutParams.y = dragAccumY.roundToInt()
                  runCatching { windowManager.updateViewLayout(this@apply, overlayLayoutParams) }
                }
              },
          )
        }
      }

    lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
    lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

    windowManager.addView(floatingView, overlayLayoutParams)

    serviceScope.launch {
      OverlayPreferencesRepository(applicationContext).preferences.collect { prefs ->
        val current = overlayState.value
        val intervalChanged = prefs.intervalMs != current.intervalMs
        val selectedItemsChanged = prefs.selectedItems != current.selectedItems
        overlayState.value =
          current.copy(
            selectedItems = prefs.selectedItems,
            textSizeSp = prefs.textSizeSp,
            useFahrenheit = prefs.useFahrenheit,
            intervalMs = prefs.intervalMs,
          )
        if ((intervalChanged || selectedItemsChanged) && screenInteractive) {
          startPolling()
        }
      }
    }

    val screenFilter =
      IntentFilter().apply {
        addAction(Intent.ACTION_SCREEN_OFF)
        addAction(Intent.ACTION_SCREEN_ON)
      }
    ContextCompat.registerReceiver(this, screenReceiver, screenFilter, ContextCompat.RECEIVER_NOT_EXPORTED)

    if (screenInteractive) {
      startPolling()
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    super.onStartCommand(intent, flags, startId)
    if (intent?.action == ACTION_STOP) {
      stopSelf()
      return START_NOT_STICKY
    }

    if (intent != null) {
      val current = overlayState.value
      val useFahrenheit =
        if (intent.hasExtra(EXTRA_USE_FAHRENHEIT)) {
          intent.getBooleanExtra(EXTRA_USE_FAHRENHEIT, current.useFahrenheit)
        } else {
          current.useFahrenheit
        }
      val intervalMs =
        if (intent.hasExtra(EXTRA_INTERVAL_MS)) {
          clampOverlayIntervalMs(intent.getLongExtra(EXTRA_INTERVAL_MS, current.intervalMs))
        } else {
          current.intervalMs
        }
      val intervalChanged = intervalMs != current.intervalMs
      overlayState.value = current.copy(useFahrenheit = useFahrenheit, intervalMs = intervalMs)
      if (intervalChanged && screenInteractive) {
        startPolling()
      }
    }
    return START_STICKY
  }

  override fun onDestroy() {
    mutableIsRunning.value = false
    OverlayTileService.requestListeningState(applicationContext)
    runCatching { unregisterReceiver(screenReceiver) }
    stopPolling()
    cachedOverlayPaths = null
    serviceScope.cancel()
    if (::floatingView.isInitialized) {
      runCatching { windowManager.removeView(floatingView) }
    }
    lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
    lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
    lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun startPolling() {
    pollingJob?.cancel()
    pollingJob =
      serviceScope.launch {
        while (isActive && screenInteractive) {
          try {
            val selectedItems = overlayState.value.selectedItems
            val result =
              ThermalApi.readOverlaySnapshot(
                selectedItems = selectedItems,
                cachedPaths = cachedOverlayPaths,
              )
            cachedOverlayPaths = result.paths
            val snapshot = result.snapshot
            val cpuUsagePercent =
              if (OverlayMetricItem.CPU_LOAD in selectedItems) {
                val usage =
                  ThermalClassifier.computeCpuUsagePercent(
                    previous = previousCpuCounters,
                    current = snapshot.cpuTotalCounters,
                  )
                previousCpuCounters = snapshot.cpuTotalCounters
                usage
              } else {
                previousCpuCounters = null
                null
              }
            overlayState.value =
              overlayState.value.copy(
                snapshot = snapshot,
                cpuUsagePercent = cpuUsagePercent,
                errorSummary = null,
              )
          } catch (cancellation: CancellationException) {
            throw cancellation
          } catch (exception: ThermalException) {
            Log.w(tag, "Overlay poll failed: ${exception.error.summary}")
            overlayState.value = overlayState.value.copy(errorSummary = exception.error.summary)
          } catch (throwable: Throwable) {
            Log.w(tag, "Overlay poll failed", throwable)
            overlayState.value = overlayState.value.copy(errorSummary = throwable.message ?: "Error")
          }
          delay(overlayState.value.intervalMs)
        }
      }
  }

  private fun stopPolling() {
    pollingJob?.cancel()
    pollingJob = null
  }

  private fun startAsForeground() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val nm = getSystemService(NotificationManager::class.java)
      if (nm.getNotificationChannel(CHANNEL_ID) == null) {
        val channel =
          NotificationChannel(
            CHANNEL_ID,
            "Temperature overlay",
            NotificationManager.IMPORTANCE_LOW,
          ).apply {
            description = "Shows persistent notification while temperature overlay is active"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
          }
        nm.createNotificationChannel(channel)
      }
    }

    val stopIntent =
      Intent(this, ThermalOverlayService::class.java).apply {
        action = ACTION_STOP
      }
    val stopPendingIntent =
      PendingIntent.getService(
        this,
        0,
        stopIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val notification =
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle("KernelMan Overlay")
        .setContentText("Live temperature overlay active")
        .setOngoing(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .addAction(0, "Stop", stopPendingIntent)
        .build()

    val foregroundType =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
      } else {
        0
      }

    ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundType)
  }

  private fun isDeviceScreenInteractive(): Boolean {
    val powerManager = getSystemService(POWER_SERVICE) as PowerManager
    return powerManager.isInteractive
  }

  private fun resolveStatusBarHeight(): Int {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      return windowManager.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.statusBars()).top
    }
    val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
    return if (resId > 0) resources.getDimensionPixelSize(resId) else 0
  }

  companion object {
    private const val tag = "ThermalOverlayService"
    private const val CHANNEL_ID = "thermal_overlay"
    private const val NOTIFICATION_ID = 1001

    const val ACTION_START = "com.example.kernelman.thermal.action.START_OVERLAY"
    const val ACTION_STOP = "com.example.kernelman.thermal.action.STOP_OVERLAY"
    const val ACTION_UPDATE_CONFIG = "com.example.kernelman.thermal.action.UPDATE_OVERLAY_CONFIG"

    const val EXTRA_USE_FAHRENHEIT = "extra_use_fahrenheit"
    const val EXTRA_INTERVAL_MS = "extra_interval_ms"

    private val mutableIsRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = mutableIsRunning.asStateFlow()

    fun start(context: Context) {
      val intent =
        Intent(context, ThermalOverlayService::class.java).apply {
          action = ACTION_START
        }
      ContextCompat.startForegroundService(context, intent)
    }

    fun start(
      context: Context,
      useFahrenheit: Boolean,
      intervalMs: Long,
    ) {
      val intent =
        Intent(context, ThermalOverlayService::class.java).apply {
          action = ACTION_START
          putExtra(EXTRA_USE_FAHRENHEIT, useFahrenheit)
          putExtra(EXTRA_INTERVAL_MS, intervalMs)
        }
      ContextCompat.startForegroundService(context, intent)
    }

    fun updateConfig(
      context: Context,
      useFahrenheit: Boolean,
      intervalMs: Long,
    ) {
      if (!mutableIsRunning.value) return
      val intent =
        Intent(context, ThermalOverlayService::class.java).apply {
          action = ACTION_UPDATE_CONFIG
          putExtra(EXTRA_USE_FAHRENHEIT, useFahrenheit)
          putExtra(EXTRA_INTERVAL_MS, intervalMs)
        }
      context.startService(intent)
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, ThermalOverlayService::class.java))
    }
  }
}

private enum class OverlayIconType {
  CPU,
  GPU,
  RAM,
  BATTERY,
  BOARD,
  POWER,
}

private data class OverlayUiState(
  val snapshot: ThermalSnapshot? = null,
  val cpuUsagePercent: Float? = null,
  val selectedItems: List<OverlayMetricItem> = DefaultOverlayItems,
  val textSizeSp: Float = DefaultOverlayTextSizeSp,
  val useFahrenheit: Boolean = false,
  val intervalMs: Long = 1_000L,
  val errorSummary: String? = null,
)

private data class ResolvedOverlayEntry(
  val icon: OverlayIconType,
  val value: String,
  val color: Color,
)

@Composable
private fun ThermalOverlayPill(
  state: OverlayUiState,
  modifier: Modifier = Modifier,
) {
  val textSizeSp = state.textSizeSp
  val iconSize = (textSizeSp + 1f).dp
  val itemGap = (textSizeSp * 0.55f).coerceAtLeast(5f).dp
  val rowGap = (textSizeSp * 0.25f).coerceAtLeast(2f).dp
  val hPad = (textSizeSp * 0.8f).coerceAtLeast(8f).dp
  val vPad = (textSizeSp * 0.45f).coerceAtLeast(4f).dp

  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(10.dp),
    color = Color.Black.copy(alpha = 0.72f),
    contentColor = Color.White,
  ) {
    val snapshot = state.snapshot
    if (snapshot == null) {
      Text(
        text = state.errorSummary ?: "Reading temps…",
        style = overlayTextStyle(textSizeSp),
        modifier = Modifier.padding(horizontal = hPad, vertical = vPad),
      )
      return@Surface
    }

    val entries = resolveOverlayEntries(snapshot, state)

    Column(
      modifier = Modifier.padding(horizontal = hPad, vertical = vPad),
      verticalArrangement = Arrangement.spacedBy(rowGap),
    ) {
      if (entries.isEmpty()) {
        Text(
          text = state.errorSummary ?: "No active sensors",
          style = overlayTextStyle(textSizeSp),
        )
      } else {
        entries.chunked(3).forEach { rowEntries ->
          Row(
            horizontalArrangement = Arrangement.spacedBy(itemGap),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            rowEntries.forEach { entry ->
              OverlayMetric(
                icon = entry.icon,
                iconSize = iconSize,
                value = entry.value,
                color = entry.color,
                textSizeSp = textSizeSp,
              )
            }
          }
        }
      }
    }
  }
}

private fun resolveOverlayEntries(
  snapshot: ThermalSnapshot,
  state: OverlayUiState,
): List<ResolvedOverlayEntry> {
  val batTemp = snapshot.summary.battery?.celsius ?: snapshot.battery?.tempCelsius
  return state.selectedItems.mapNotNull { item ->
    when (item) {
      OverlayMetricItem.CPU_TEMP ->
        snapshot.summary.cpu?.let {
          ResolvedOverlayEntry(
            icon = OverlayIconType.CPU,
            value = formatCompactTemperature(it.celsius, state.useFahrenheit),
            color = overlaySeverityColor(it.celsius, ThermalCategory.CPU),
          )
        }
      OverlayMetricItem.CPU_LOAD ->
        state.cpuUsagePercent?.let { usage ->
          ResolvedOverlayEntry(
            icon = OverlayIconType.CPU,
            value = String.format(Locale.US, "%.0f%%", usage),
            color = Color.White,
          )
        } ?: ResolvedOverlayEntry(
          icon = OverlayIconType.CPU,
          value = "—",
          color = Color(0xFFB0BEC5),
        )
      OverlayMetricItem.GPU_TEMP ->
        snapshot.summary.gpu?.let {
          ResolvedOverlayEntry(
            icon = OverlayIconType.GPU,
            value = formatCompactTemperature(it.celsius, state.useFahrenheit),
            color = overlaySeverityColor(it.celsius, ThermalCategory.GPU),
          )
        }
      OverlayMetricItem.GPU_LOAD ->
        snapshot.gpu?.busyPercent?.let { busy ->
          ResolvedOverlayEntry(
            icon = OverlayIconType.GPU,
            value = String.format(Locale.US, "%.0f%%", busy),
            color = Color.White,
          )
        }
      OverlayMetricItem.GPU_CLOCK ->
        snapshot.gpu?.curFreqMhz?.let { mhz ->
          ResolvedOverlayEntry(
            icon = OverlayIconType.GPU,
            value = String.format(Locale.US, "%.0fMHz", mhz),
            color = Color.White,
          )
        }
      OverlayMetricItem.RAM_USAGE ->
        snapshot.memory?.usedPercent?.let { usedPct ->
          ResolvedOverlayEntry(
            icon = OverlayIconType.RAM,
            value = String.format(Locale.US, "%.0f%%", usedPct),
            color = Color.White,
          )
        }
      OverlayMetricItem.BATTERY_TEMP ->
        batTemp?.let {
          ResolvedOverlayEntry(
            icon = OverlayIconType.BATTERY,
            value = formatCompactTemperature(it, state.useFahrenheit),
            color = overlaySeverityColor(it, ThermalCategory.BATTERY),
          )
        }
      OverlayMetricItem.BOARD_TEMP ->
        snapshot.summary.skinBoard?.let {
          ResolvedOverlayEntry(
            icon = OverlayIconType.BOARD,
            value = formatCompactTemperature(it.celsius, state.useFahrenheit),
            color = overlaySeverityColor(it.celsius, ThermalCategory.SKIN_BOARD),
          )
        }
      OverlayMetricItem.BATTERY_WATTS ->
        snapshot.battery?.powerWatts?.let { w ->
          val sign = if (w > 0.05) "+" else if (w < -0.05) "-" else ""
          ResolvedOverlayEntry(
            icon = OverlayIconType.POWER,
            value = String.format(Locale.US, "%s%.1fW", sign, abs(w)),
            color = Color(0xFFB0BEC5),
          )
        }
      OverlayMetricItem.BATTERY_PERCENT ->
        snapshot.battery?.capacityPercent?.let { pct ->
          ResolvedOverlayEntry(
            icon = OverlayIconType.BATTERY,
            value = "$pct%",
            color = Color.White,
          )
        }
      OverlayMetricItem.BYPASS_STATUS ->
        snapshot.battery?.let { bat ->
          val currentMa = bat.rawCurrentUa?.div(1_000L)
          val fccUa = bat.constantChargeCurrentUa
          val usbOnline = bat.usbOnline == true
          val isBypass = usbOnline && fccUa != null && fccUa <= 500_000L
          val formattedCurrent =
            when {
              currentMa == null -> "—"
              abs(currentMa) >= 1_000L -> String.format(Locale.US, "%+.1fA", currentMa / 1_000.0)
              else -> "${currentMa}mA"
            }
          when {
            isBypass ->
              ResolvedOverlayEntry(
                icon = OverlayIconType.POWER,
                value = "BYP ${currentMa ?: 0}mA",
                color = Color(0xFF4ADE80),
              )
            usbOnline ->
              ResolvedOverlayEntry(
                icon = OverlayIconType.POWER,
                value = formattedCurrent,
                color = Color(0xFF60A5FA),
              )
            else ->
              ResolvedOverlayEntry(
                icon = OverlayIconType.POWER,
                value = formattedCurrent,
                color = Color(0xFFB0BEC5),
              )
          }
        }
    }
  }
}

@Composable
private fun OverlayMetric(
  icon: OverlayIconType,
  iconSize: Dp,
  value: String,
  color: Color,
  textSizeSp: Float,
) {
  Row(
    horizontalArrangement = Arrangement.spacedBy(3.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    OverlayMetricIcon(
      type = icon,
      tint = Color(0xFFB0BEC5),
      size = iconSize,
    )
    Text(
      text = value,
      style = overlayTextStyle(textSizeSp).copy(color = color, fontWeight = FontWeight.SemiBold),
    )
  }
}

@Composable
private fun OverlayMetricIcon(
  type: OverlayIconType,
  tint: Color,
  size: Dp,
) {
  Canvas(modifier = Modifier.size(size)) {
    val w = this.size.width
    val h = this.size.height
    val stroke = (w * 0.11f).coerceAtLeast(1.2f)
    val style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)

    when (type) {
      OverlayIconType.CPU -> {
        val pad = w * 0.22f
        val body = w - pad * 2f
        drawRoundRect(
          color = tint,
          topLeft = Offset(pad, pad),
          size = Size(body, body),
          cornerRadius = CornerRadius(w * 0.1f, w * 0.1f),
          style = style,
        )
        val p1 = w * 0.37f
        val p2 = w * 0.63f
        listOf(p1, p2).forEach { pos ->
          drawLine(tint, Offset(pos, w * 0.06f), Offset(pos, pad), strokeWidth = stroke, cap = StrokeCap.Round)
          drawLine(tint, Offset(pos, w - pad), Offset(pos, w * 0.94f), strokeWidth = stroke, cap = StrokeCap.Round)
          drawLine(tint, Offset(w * 0.06f, pos), Offset(pad, pos), strokeWidth = stroke, cap = StrokeCap.Round)
          drawLine(tint, Offset(w - pad, pos), Offset(w * 0.94f, pos), strokeWidth = stroke, cap = StrokeCap.Round)
        }
      }
      OverlayIconType.GPU -> {
        drawRoundRect(
          color = tint,
          topLeft = Offset(w * 0.08f, h * 0.22f),
          size = Size(w * 0.84f, h * 0.54f),
          cornerRadius = CornerRadius(w * 0.1f, w * 0.1f),
          style = style,
        )
        drawCircle(
          color = tint,
          radius = w * 0.14f,
          center = Offset(w * 0.4f, h * 0.49f),
          style = style,
        )
        drawLine(
          color = tint,
          start = Offset(w * 0.68f, h * 0.36f),
          end = Offset(w * 0.68f, h * 0.62f),
          strokeWidth = stroke,
          cap = StrokeCap.Round,
        )
      }
      OverlayIconType.RAM -> {
        drawRoundRect(
          color = tint,
          topLeft = Offset(w * 0.08f, h * 0.24f),
          size = Size(w * 0.84f, h * 0.44f),
          cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
          style = style,
        )
        listOf(0.24f, 0.42f, 0.58f, 0.76f).forEach { xFrac ->
          drawLine(
            color = tint,
            start = Offset(w * xFrac, h * 0.68f),
            end = Offset(w * xFrac, h * 0.86f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
          )
        }
      }
      OverlayIconType.BATTERY -> {
        drawRoundRect(
          color = tint,
          topLeft = Offset(w * 0.08f, h * 0.26f),
          size = Size(w * 0.74f, h * 0.48f),
          cornerRadius = CornerRadius(w * 0.1f, w * 0.1f),
          style = style,
        )
        drawLine(
          color = tint,
          start = Offset(w * 0.9f, h * 0.39f),
          end = Offset(w * 0.9f, h * 0.61f),
          strokeWidth = stroke * 1.15f,
          cap = StrokeCap.Round,
        )
        drawRect(
          color = tint,
          topLeft = Offset(w * 0.22f, h * 0.39f),
          size = Size(w * 0.34f, h * 0.22f),
        )
      }
      OverlayIconType.BOARD -> {
        drawRoundRect(
          color = tint,
          topLeft = Offset(w * 0.24f, h * 0.08f),
          size = Size(w * 0.52f, h * 0.84f),
          cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
          style = style,
        )
        drawLine(
          color = tint,
          start = Offset(w * 0.4f, h * 0.76f),
          end = Offset(w * 0.6f, h * 0.76f),
          strokeWidth = stroke,
          cap = StrokeCap.Round,
        )
      }
      OverlayIconType.POWER -> {
        val bolt =
          Path().apply {
            moveTo(w * 0.58f, h * 0.08f)
            lineTo(w * 0.24f, h * 0.54f)
            lineTo(w * 0.50f, h * 0.54f)
            lineTo(w * 0.42f, h * 0.92f)
            lineTo(w * 0.76f, h * 0.46f)
            lineTo(w * 0.50f, h * 0.46f)
            close()
          }
        drawPath(path = bolt, color = tint)
      }
    }
  }
}

private fun formatCompactTemperature(
  celsius: Double,
  useFahrenheit: Boolean,
): String {
  val value = if (useFahrenheit) (celsius * 9.0 / 5.0) + 32.0 else celsius
  val unit = if (useFahrenheit) "°F" else "°C"
  return String.format(Locale.US, "%.1f%s", value, unit)
}

private fun overlayTextStyle(textSizeSp: Float): TextStyle =
  TextStyle(
    fontSize = textSizeSp.sp,
    lineHeight = (textSizeSp + 3f).sp,
    color = Color.White,
    fontFeatureSettings = "tnum",
  )

private fun overlaySeverityColor(
  celsius: Double,
  category: ThermalCategory,
): Color =
  when (ThermalClassifier.severityFor(celsius, category)) {
    ThermalSeverity.NORMAL -> Color.White
    ThermalSeverity.WARM -> Color(0xFFFFCA28)
    ThermalSeverity.HOT -> Color(0xFFFF6E6E)
  }
