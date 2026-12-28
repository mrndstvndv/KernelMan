package com.example.kernelman.thermal

import android.annotation.SuppressLint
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
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.kernelman.R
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

class ThermalOverlayService : Service() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var pollingJob: Job? = null

  private lateinit var windowManager: WindowManager
  private lateinit var overlayPillView: OverlayPillView
  private lateinit var overlayLayoutParams: WindowManager.LayoutParams

  private var overlayState = OverlayUiState()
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
          setFrameRateBoostOnTouchEnabled(false)
          setFrameRatePowerSavingsBalanced(true)
        }
      }

    overlayPillView = OverlayPillView(this)
    attachDragListener(overlayPillView)
    overlayPillView.render(overlayState)

    windowManager.addView(overlayPillView, overlayLayoutParams)

    serviceScope.launch {
      OverlayPreferencesRepository(applicationContext).preferences.collect { prefs ->
        val current = overlayState
        val intervalChanged = prefs.intervalMs != current.intervalMs
        val selectedItemsChanged = prefs.selectedItems != current.selectedItems
        updateOverlayState { state ->
          state.copy(
            selectedItems = prefs.selectedItems,
            textSizeSp = prefs.textSizeSp,
            useFahrenheit = prefs.useFahrenheit,
            intervalMs = prefs.intervalMs,
          )
        }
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
      val current = overlayState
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
      updateOverlayState { state ->
        state.copy(useFahrenheit = useFahrenheit, intervalMs = intervalMs)
      }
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
    if (::overlayPillView.isInitialized) {
      runCatching { windowManager.removeView(overlayPillView) }
    }
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun updateOverlayState(transform: (OverlayUiState) -> OverlayUiState) {
    val next = transform(overlayState)
    overlayState = next
    if (::overlayPillView.isInitialized) {
      overlayPillView.render(next)
    }
  }

  @SuppressLint("ClickableViewAccessibility")
  private fun attachDragListener(view: View) {
    var startRawX = 0f
    var startRawY = 0f
    var startWindowX = 0
    var startWindowY = 0
    var moved = false
    val touchSlop = ViewConfiguration.get(this).scaledTouchSlop

    view.setOnTouchListener { target, event ->
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          startRawX = event.rawX
          startRawY = event.rawY
          startWindowX = overlayLayoutParams.x
          startWindowY = overlayLayoutParams.y
          moved = false
          true
        }
        MotionEvent.ACTION_MOVE -> {
          val dx = event.rawX - startRawX
          val dy = event.rawY - startRawY
          if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
            moved = true
          }
          if (moved) {
            val nextX = (startWindowX + dx).roundToInt()
            val nextY = (startWindowY + dy).roundToInt()
            if (nextX != overlayLayoutParams.x || nextY != overlayLayoutParams.y) {
              overlayLayoutParams.x = nextX
              overlayLayoutParams.y = nextY
              runCatching { windowManager.updateViewLayout(target, overlayLayoutParams) }
            }
          }
          true
        }
        MotionEvent.ACTION_UP -> {
          if (!moved) {
            target.performClick()
          }
          true
        }
        MotionEvent.ACTION_CANCEL -> true
        else -> false
      }
    }
  }

  private fun startPolling() {
    pollingJob?.cancel()
    pollingJob =
      serviceScope.launch {
        while (isActive && screenInteractive) {
          try {
            val selectedItems = overlayState.selectedItems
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
            updateOverlayState { state ->
              state.copy(
                snapshot = snapshot,
                cpuUsagePercent = cpuUsagePercent,
                errorSummary = null,
              )
            }
          } catch (cancellation: CancellationException) {
            throw cancellation
          } catch (exception: ThermalException) {
            Log.w(tag, "Overlay poll failed: ${exception.error.summary}")
            updateOverlayState { state -> state.copy(errorSummary = exception.error.summary) }
          } catch (throwable: Throwable) {
            Log.w(tag, "Overlay poll failed", throwable)
            updateOverlayState { state -> state.copy(errorSummary = throwable.message ?: "Error") }
          }
          delay(overlayState.intervalMs)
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
