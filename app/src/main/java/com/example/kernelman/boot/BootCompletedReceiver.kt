package com.example.kernelman.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.kernelman.battery.BatteryMonitorPreferences
import com.example.kernelman.battery.BatteryMonitorService
import com.example.kernelman.doctor.DoctorPreferencesRepository
import com.example.kernelman.profile.CpuProfileRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BootCompletedReceiver : BroadcastReceiver() {
  private companion object {
    const val tag = "BootCompletedReceiver"
    const val profileWorkName = "apply-profile-on-boot"
    const val swapWorkName = "disable-swap-on-boot"
    const val doctorWorkName = "apply-doctor-mitigations-on-boot"
    const val retryBackoffSeconds = 15L
  }

  override fun onReceive(context: Context, intent: Intent) {
    val isBoot = intent.action == Intent.ACTION_BOOT_COMPLETED
    if (!isBoot && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return

    val pendingResult = goAsync()
    val applicationContext = context.applicationContext
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
      try {
        startBatteryMonitorIfEnabled(applicationContext, isBoot)
        if (isBoot) scheduleBootApplyIfEnabled(applicationContext)
      } catch (throwable: Throwable) {
        Log.e(tag, "Failed to schedule boot apply", throwable)
      } finally {
        pendingResult.finish()
      }
    }
  }

  /** Both broadcasts exempt the app from background start limits. An update stops the service, so it resumes too. */
  private suspend fun startBatteryMonitorIfEnabled(context: Context, isBoot: Boolean) {
    try {
      val preferences = BatteryMonitorPreferences(context).preferences.first()
      if (preferences.monitoringEnabled && (preferences.startOnBoot || !isBoot)) {
        BatteryMonitorService.start(context)
      }
    } catch (throwable: Throwable) {
      // Must never get in the way of applying the boot profile. Opening the app resumes monitoring.
      Log.e(tag, "Failed to start battery monitor", throwable)
    }
  }

  private suspend fun scheduleBootApplyIfEnabled(context: Context) {
    val state = CpuProfileRepository(context).state.first()
    val doctorPrefs = DoctorPreferencesRepository(context).preferences.first()
    val hasDoctorMitigations = doctorPrefs.stopOnBootMitigationIds.isNotEmpty()
    if (!state.bootSettings.enabled && !state.swapSettings.disableAtBoot && !hasDoctorMitigations) return

    val workManager = WorkManager.getInstance(context)
    val delaySeconds = state.bootSettings.delaySeconds.toLong()

    if (state.bootSettings.enabled) {
      val request =
        OneTimeWorkRequestBuilder<ApplyBootProfileWorker>()
          .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
          .setBackoffCriteria(BackoffPolicy.LINEAR, retryBackoffSeconds, TimeUnit.SECONDS)
          .build()
      workManager.enqueueUniqueWork(profileWorkName, ExistingWorkPolicy.REPLACE, request)
    }

    if (state.swapSettings.disableAtBoot) {
      val request =
        OneTimeWorkRequestBuilder<ApplySwapOnBootWorker>()
          .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
          .setBackoffCriteria(BackoffPolicy.LINEAR, retryBackoffSeconds, TimeUnit.SECONDS)
          .build()
      workManager.enqueueUniqueWork(swapWorkName, ExistingWorkPolicy.REPLACE, request)
    }

    if (hasDoctorMitigations) {
      val request =
        OneTimeWorkRequestBuilder<ApplyDoctorMitigationsOnBootWorker>()
          .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
          .setBackoffCriteria(BackoffPolicy.LINEAR, retryBackoffSeconds, TimeUnit.SECONDS)
          .build()
      workManager.enqueueUniqueWork(doctorWorkName, ExistingWorkPolicy.REPLACE, request)
    }
  }
}
