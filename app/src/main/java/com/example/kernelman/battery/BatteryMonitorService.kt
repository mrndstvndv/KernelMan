package com.example.kernelman.battery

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
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.kernelman.MainActivity
import com.example.kernelman.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Records battery history passively. It holds no wakelock, sets no alarm and never polls: every checkpoint
 * piggybacks on a broadcast Android delivers while the phone is already awake.
 */
class BatteryMonitorService : Service() {
  private sealed interface Event {
    data class Record(val trigger: SampleTrigger) : Event

    data class BatteryChanged(val passive: PassiveState, val powerFlowChanged: Boolean) : Event

    data object Stop : Event
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val events = Channel<Event>(Channel.UNLIMITED)
  private lateinit var recorder: BatteryRecorder
  private var screenOffSinceMs: Long? = null
  private var lastPowerFlow: String? = null
  private var lastNotificationText: String? = null
  private val lastAlertAtMs = HashMap<AnomalyRule, Long>()
  private val batteryTempC = MutableStateFlow<Double?>(null)

  private val receiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) {
        val nowMs = SystemClock.elapsedRealtime()
        when (intent.action) {
          Intent.ACTION_BATTERY_CHANGED -> {
            val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (tenths != Int.MIN_VALUE) batteryTempC.value = tenths / 10.0
            events.trySend(batteryChanged(intent, nowMs))
          }
          Intent.ACTION_POWER_CONNECTED -> events.trySend(Event.Record(SampleTrigger.PLUGGED))
          Intent.ACTION_POWER_DISCONNECTED -> events.trySend(Event.Record(SampleTrigger.UNPLUGGED))
          Intent.ACTION_SCREEN_OFF -> {
            recorder.screenClock.onScreenChanged(on = false, elapsedMs = nowMs)
            screenOffSinceMs = nowMs
            events.trySend(Event.Record(SampleTrigger.SCREEN_OFF))
          }
          Intent.ACTION_SCREEN_ON -> {
            recorder.screenClock.onScreenChanged(on = true, elapsedMs = nowMs)
            val offMs = screenOffSinceMs?.let { nowMs - it } ?: 0L
            screenOffSinceMs = null
            if (CheckpointPolicy.shouldRecordScreenOn(offMs)) events.trySend(Event.Record(SampleTrigger.SCREEN_ON))
          }
          Intent.ACTION_SHUTDOWN -> events.trySend(Event.Record(SampleTrigger.SHUTDOWN))
        }
      }
    }

  override fun onCreate() {
    super.onCreate()
    recorder = BatteryRecorder.get(applicationContext)
    startAsForeground()
    mutableIsRunning.value = true

    val screenOn = BatteryTelemetryApi.isScreenOn(this)
    val nowMs = SystemClock.elapsedRealtime()
    recorder.screenClock.onScreenChanged(screenOn, nowMs)
    if (!screenOn) screenOffSinceMs = nowMs

    scope.launch { runEvents() }
    events.trySend(Event.Record(SampleTrigger.SERVICE_START))

    val filter =
      IntentFilter().apply {
        addAction(Intent.ACTION_BATTERY_CHANGED)
        addAction(Intent.ACTION_POWER_CONNECTED)
        addAction(Intent.ACTION_POWER_DISCONNECTED)
        addAction(Intent.ACTION_SCREEN_ON)
        addAction(Intent.ACTION_SCREEN_OFF)
        addAction(Intent.ACTION_SHUTDOWN)
      }
    ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

    // Checkpoints requested by the Battery screen or an export refresh the notification too.
    scope.launch { recorder.live.collect { live -> if (live != null) updateNotification(live) } }
    scope.launch { watchTemperature() }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      events.trySend(Event.Stop)
      return START_NOT_STICKY
    }
    return START_STICKY
  }

  override fun onDestroy() {
    mutableIsRunning.value = false
    runCatching { unregisterReceiver(receiver) }
    events.close()
    scope.cancel()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private suspend fun runEvents() {
    // Only an app that was told to monitor may keep doing so, e.g. after Android restarts a killed service.
    if (!BatteryMonitorPreferences(applicationContext).preferences.first().monitoringEnabled) {
      stopSelf()
      return
    }
    recorder.pruneIfConfigured()
    for (event in events) {
      when (event) {
        is Event.Record -> if (!isDuplicate(event.trigger)) record(event.trigger)
        is Event.BatteryChanged -> {
          val trigger =
            CheckpointPolicy.onBatteryChanged(recorder.lastSample, event.passive)
              ?: SampleTrigger.BYPASS_CHANGED.takeIf { event.powerFlowChanged && event.passive.plugged }
          if (trigger != null) record(trigger)
        }
        Event.Stop -> {
          BatteryMonitorPreferences(applicationContext).setMonitoringEnabled(false)
          record(SampleTrigger.SERVICE_STOP)
          stopSelf()
          return
        }
      }
    }
  }

  /** Separate from checkpoints, which can take seconds of root work and don't run on every temperature change. */
  private suspend fun watchTemperature() {
    val alarm = BatteryTempAlarm()
    val limits =
      BatteryMonitorPreferences(applicationContext)
        .preferences
        .map { prefs -> prefs.tempAlertC.takeIf { prefs.monitoringEnabled && prefs.tempAlertEnabled } }
        .distinctUntilChanged()
    combine(batteryTempC.filterNotNull(), limits) { tempC, limitC -> tempC to limitC }.collect { (tempC, limitC) ->
      if (alarm.onReading(tempC, limitC) && limitC != null) alertTemperature(tempC, limitC)
    }
  }

  /** A plug change arrives both as its own broadcast and as a battery change; the first one already recorded it. */
  private fun isDuplicate(trigger: SampleTrigger): Boolean {
    val last = recorder.lastSample ?: return false
    if (SystemClock.elapsedRealtime() - last.elapsedRealtimeMs > DUPLICATE_WINDOW_MS) return false
    return when (trigger) {
      SampleTrigger.PLUGGED -> last.usbOnline
      SampleTrigger.UNPLUGGED -> !last.usbOnline
      else -> false
    }
  }

  private suspend fun record(trigger: SampleTrigger) {
    try {
      val news = recorder.checkpoint(trigger)
      if (news.isNotEmpty()) alert(news)
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (throwable: Throwable) {
      Log.e(tag, "Checkpoint $trigger failed", throwable)
    }
  }

  private fun batteryChanged(intent: Intent, nowMs: Long): Event.BatteryChanged {
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    val flow = if (plugged) powerFlow(intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) else null
    val changed = flow != null && lastPowerFlow != null && flow != lastPowerFlow
    lastPowerFlow = flow
    return Event.BatteryChanged(
      passive = PassiveState(capacityPct = if (level >= 0 && scale > 0) level * 100 / scale else null, plugged = plugged, elapsedRealtimeMs = nowMs),
      powerFlowChanged = changed,
    )
  }

  /** A cheap fingerprint that changes when Bypass starts or stops while plugged in, without touching root. */
  private fun powerFlow(status: Int): String {
    val current = getSystemService(BatteryManager::class.java).getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
    val flowing = current != Long.MIN_VALUE && (current > BYPASS_CURRENT_LIMIT_UA || current < -BYPASS_CURRENT_LIMIT_UA)
    return "$status/$flowing"
  }

  // region Notifications

  private fun startAsForeground() {
    createChannel(CHANNEL_ONGOING, "Battery monitor", "Ongoing charge cycle status", NotificationManager.IMPORTANCE_LOW)
    val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
    ServiceCompat.startForeground(this, NOTIFICATION_ID, ongoingNotification("Watching this charge cycle"), type)
  }

  private fun updateNotification(live: LiveSummary) {
    val text = notificationText(live)
    if (text == lastNotificationText) return
    lastNotificationText = text
    notify(NOTIFICATION_ID, ongoingNotification(text))
  }

  private fun ongoingNotification(text: String): Notification {
    val stopIntent =
      PendingIntent.getService(
        this,
        0,
        Intent(this, BatteryMonitorService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    return NotificationCompat
      .Builder(this, CHANNEL_ONGOING)
      .setSmallIcon(R.drawable.ic_stat_battery)
      .setContentTitle("Battery monitor")
      .setContentText(text)
      .setContentIntent(openBatteryTab())
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setSilent(true)
      .setShowWhen(false)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .addAction(0, "Stop", stopIntent)
      .build()
  }

  private suspend fun alert(anomalies: List<BatteryAnomaly>) {
    if (!BatteryMonitorPreferences(applicationContext).preferences.first().alertsEnabled) return
    val nowMs = SystemClock.elapsedRealtime()
    anomalies.distinctBy(BatteryAnomaly::ruleId).forEach { anomaly ->
      val previousMs = lastAlertAtMs[anomaly.ruleId]
      if (previousMs != null && nowMs - previousMs < ALERT_COOLDOWN_MS) return@forEach
      lastAlertAtMs[anomaly.ruleId] = nowMs
      createChannel(CHANNEL_ALERTS, "Battery alerts", "Overheating and heavy drain", NotificationManager.IMPORTANCE_DEFAULT)
      val notification =
        NotificationCompat
          .Builder(this, CHANNEL_ALERTS)
          .setSmallIcon(R.drawable.ic_stat_battery)
          .setContentTitle(anomaly.title)
          .setContentText(anomaly.plainSummary)
          .setStyle(NotificationCompat.BigTextStyle().bigText("${anomaly.plainSummary}\n${anomaly.actionHint}"))
          .setContentIntent(openBatteryTab())
          .setAutoCancel(true)
          .setPriority(NotificationCompat.PRIORITY_DEFAULT)
          .build()
      notify(ALERT_NOTIFICATION_BASE_ID + anomaly.ruleId.ordinal, notification)
    }
  }

  private fun alertTemperature(tempC: Double, limitC: Int) {
    createChannel(CHANNEL_TEMPERATURE, "Battery temperature", "The battery reached the temperature you set", NotificationManager.IMPORTANCE_HIGH)
    val notification =
      NotificationCompat
        .Builder(this, CHANNEL_TEMPERATURE)
        .setSmallIcon(R.drawable.ic_stat_battery)
        .setContentTitle("Battery is at ${BatteryFormat.temp(tempC)}")
        .setContentText("It reached your $limitC°C alert.")
        .setContentIntent(openBatteryTab())
        .setAutoCancel(true)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .build()
    notify(TEMPERATURE_NOTIFICATION_ID, notification)
  }

  private fun openBatteryTab(): PendingIntent =
    PendingIntent.getActivity(
      this,
      0,
      Intent(this, MainActivity::class.java)
        .setAction(ACTION_OPEN_BATTERY)
        .putExtra(MainActivity.EXTRA_DESTINATION, MainActivity.DESTINATION_BATTERY)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

  private fun createChannel(id: String, name: String, description: String, importance: Int) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val channel =
      NotificationChannel(id, name, importance).apply {
        this.description = description
        if (importance == NotificationManager.IMPORTANCE_LOW) setShowBadge(false)
        lockscreenVisibility = Notification.VISIBILITY_PRIVATE
      }
    getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
  }

  private fun notify(id: Int, notification: Notification) {
    try {
      NotificationManagerCompat.from(this).notify(id, notification)
    } catch (_: SecurityException) {
      // Without notification permission the service still runs; there is just nothing to show.
    }
  }

  // endregion

  companion object {
    private const val tag = "BatteryMonitorService"
    private const val CHANNEL_ONGOING = "battery_monitor_ongoing"
    private const val CHANNEL_ALERTS = "battery_monitor_alerts"
    private const val CHANNEL_TEMPERATURE = "battery_monitor_temperature"
    private const val NOTIFICATION_ID = 1002
    private const val TEMPERATURE_NOTIFICATION_ID = 1003
    private const val ALERT_NOTIFICATION_BASE_ID = 1100
    private const val ALERT_COOLDOWN_MS = 60 * 60_000L
    private const val DUPLICATE_WINDOW_MS = 3_000L
    private const val BYPASS_CURRENT_LIMIT_UA = 50_000L
    private const val ACTION_STOP = "com.example.kernelman.battery.action.STOP_MONITOR"
    private const val ACTION_OPEN_BATTERY = "com.example.kernelman.battery.action.OPEN_BATTERY"

    private val mutableIsRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = mutableIsRunning.asStateFlow()

    fun liveSummary(context: Context): StateFlow<LiveSummary?> = BatteryRecorder.get(context).live

    /** Call after persisting `monitoringEnabled = true`; the service stops itself otherwise. */
    fun start(context: Context) {
      ContextCompat.startForegroundService(context, Intent(context, BatteryMonitorService::class.java))
    }

    fun stop(context: Context) {
      if (!mutableIsRunning.value) return
      context.startService(Intent(context, BatteryMonitorService::class.java).setAction(ACTION_STOP))
    }

    internal fun notificationText(live: LiveSummary): String {
      val sample = live.sample
      val cycle = live.cycle
      val temp = sample.batteryTempC?.let(BatteryFormat::temp)
      val pct = sample.capacityPct?.let { "$it%" }
      val parts =
        when {
          sample.isBypass -> listOf("Bypass", pct, temp)
          sample.isCharging -> listOf("Charging", pct, sample.powerMw?.let { "+${BatteryFormat.watts(it / 1000.0)}" }, temp)
          sample.usbOnline -> listOf("Plugged in", pct, temp)
          cycle != null ->
            listOf(
              BatteryFormat.duration(cycle.onBatteryMs),
              if (cycle.startPct != null && pct != null) "${cycle.startPct}% → $pct" else pct,
              cycle.screenOffDrainPctPerHour?.let { "${BatteryFormat.rate(it)} standby" },
              temp,
            )
          else -> listOf(pct, temp)
        }
      return parts.filterNotNull().joinToString(" · ")
    }
  }
}
