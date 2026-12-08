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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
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
      val useFahrenheit = intent.getBooleanExtra(EXTRA_USE_FAHRENHEIT, current.useFahrenheit)
      val intervalMs = intent.getLongExtra(EXTRA_INTERVAL_MS, current.intervalMs).coerceAtLeast(250L)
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
    runCatching { unregisterReceiver(screenReceiver) }
    stopPolling()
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
            val snapshot = ThermalApi.readSnapshot()
            overlayState.value =
              overlayState.value.copy(
                snapshot = snapshot,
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

private data class OverlayUiState(
  val snapshot: ThermalSnapshot? = null,
  val useFahrenheit: Boolean = false,
  val intervalMs: Long = 1_000L,
  val errorSummary: String? = null,
)

@Composable
private fun ThermalOverlayPill(
  state: OverlayUiState,
  modifier: Modifier = Modifier,
) {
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
        style = overlayTextStyle(),
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
      )
      return@Surface
    }

    val cpu = snapshot.summary.cpu
    val gpu = snapshot.summary.gpu
    val batTemp = snapshot.summary.battery?.celsius ?: snapshot.battery?.tempCelsius
    val brd = snapshot.summary.skinBoard
    val watts = snapshot.battery?.powerWatts

    Column(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      if (cpu != null || gpu != null) {
        Row(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          cpu?.let {
            OverlayMetric(
              label = "CPU",
              value = ThermalClassifier.formatTemperature(it.celsius, state.useFahrenheit),
              color = overlaySeverityColor(it.celsius, ThermalCategory.CPU),
            )
          }
          gpu?.let {
            OverlayMetric(
              label = "GPU",
              value = ThermalClassifier.formatTemperature(it.celsius, state.useFahrenheit),
              color = overlaySeverityColor(it.celsius, ThermalCategory.GPU),
            )
          }
        }
      }

      if (batTemp != null || brd != null || watts != null) {
        Row(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          batTemp?.let {
            OverlayMetric(
              label = "BAT",
              value = ThermalClassifier.formatTemperature(it, state.useFahrenheit),
              color = overlaySeverityColor(it, ThermalCategory.BATTERY),
            )
          }
          brd?.let {
            OverlayMetric(
              label = "BRD",
              value = ThermalClassifier.formatTemperature(it.celsius, state.useFahrenheit),
              color = overlaySeverityColor(it.celsius, ThermalCategory.SKIN_BOARD),
            )
          }
          watts?.let { w ->
            val sign = if (w > 0.05) "+" else if (w < -0.05) "-" else ""
            OverlayMetric(
              label = "",
              value = String.format(Locale.US, "%s%.1fW", sign, abs(w)),
              color = Color(0xFFB0BEC5),
            )
          }
        }
      }

      if (cpu == null && gpu == null && batTemp == null && brd == null) {
        Text(
          text = state.errorSummary ?: "No active sensors",
          style = overlayTextStyle(),
        )
      }
    }
  }
}

@Composable
private fun OverlayMetric(
  label: String,
  value: String,
  color: Color,
) {
  Row(
    horizontalArrangement = Arrangement.spacedBy(3.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (label.isNotEmpty()) {
      Text(
        text = label,
        style = overlayTextStyle().copy(color = Color(0xFFB0BEC5), fontWeight = FontWeight.Medium),
      )
    }
    Text(
      text = value,
      style = overlayTextStyle().copy(color = color, fontWeight = FontWeight.SemiBold),
    )
  }
}

private fun overlayTextStyle(): TextStyle =
  TextStyle(
    fontSize = 11.sp,
    lineHeight = 14.sp,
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
