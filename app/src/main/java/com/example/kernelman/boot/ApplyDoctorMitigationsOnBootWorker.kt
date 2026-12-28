package com.example.kernelman.boot

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.kernelman.doctor.DoctorBootApplyResult
import com.example.kernelman.doctor.DoctorBootApplyStatus
import com.example.kernelman.doctor.DoctorMitigations
import com.example.kernelman.doctor.DoctorPreferencesRepository
import com.example.kernelman.doctor.DoctorTelemetryApi
import com.example.kernelman.doctor.VendorServiceState
import com.example.kernelman.profile.isRetryableBootApplyFailure
import com.example.kernelman.profile.toKernelProfileErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

class ApplyDoctorMitigationsOnBootWorker(
  appContext: Context,
  workerParameters: WorkerParameters,
) : CoroutineWorker(appContext, workerParameters) {
  private companion object {
    const val tag = "ApplyDoctorBootWorker"
    const val maxAttempts = 5
  }

  private val preferencesRepository = DoctorPreferencesRepository(appContext)

  override suspend fun doWork(): Result {
    val prefs = preferencesRepository.preferences.first()
    val enabled = prefs.stopOnBootMitigationIds.mapNotNull(DoctorMitigations::findById)
    if (enabled.isEmpty()) return Result.success()

    return try {
      val states = DoctorTelemetryApi.readServiceStates(enabled)
      val stopped = mutableListOf<String>()
      val failed = mutableListOf<String>()

      for (mitigation in enabled) {
        val currentState = states[mitigation.serviceName] ?: VendorServiceState.UNKNOWN
        if (currentState == VendorServiceState.ABSENT || currentState == VendorServiceState.STOPPED) {
          continue
        }
        val confirmed = DoctorTelemetryApi.setVendorServiceRunning(mitigation.serviceName, start = false)
        if (confirmed == VendorServiceState.STOPPED) {
          stopped += mitigation.serviceName
        } else {
          failed += "${mitigation.serviceName} (${confirmed.label})"
        }
      }

      val (result, message) =
        when {
          failed.isNotEmpty() ->
            DoctorBootApplyResult.FAILED to "Could not stop: ${failed.joinToString()}"
          stopped.isEmpty() ->
            DoctorBootApplyResult.SKIPPED to "Configured services were already stopped or not present."
          else ->
            DoctorBootApplyResult.SUCCESS to "Stopped after boot: ${stopped.joinToString()}"
        }

      preferencesRepository.setBootApplyStatus(
        DoctorBootApplyStatus(
          lastAttemptAtEpochMs = System.currentTimeMillis(),
          lastResult = result,
          lastMessage = message,
        ),
      )

      if (result == DoctorBootApplyResult.FAILED) {
        Log.w(tag, message)
        Result.failure()
      } else {
        Log.i(tag, message)
        Result.success()
      }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (throwable: Throwable) {
      val message = throwable.toKernelProfileErrorMessage()
      val shouldRetry = throwable.isRetryableBootApplyFailure() && runAttemptCount < maxAttempts - 1
      if (shouldRetry) {
        val retryMessage = "Attempt ${runAttemptCount + 1} of $maxAttempts failed. Retrying. $message"
        Log.w(tag, retryMessage, throwable)
        preferencesRepository.setBootApplyStatus(
          DoctorBootApplyStatus(
            lastAttemptAtEpochMs = System.currentTimeMillis(),
            lastResult = DoctorBootApplyResult.FAILED,
            lastMessage = retryMessage,
          ),
        )
        Result.retry()
      } else {
        Log.e(tag, "Boot doctor mitigation apply failed: $message", throwable)
        preferencesRepository.setBootApplyStatus(
          DoctorBootApplyStatus(
            lastAttemptAtEpochMs = System.currentTimeMillis(),
            lastResult = DoctorBootApplyResult.FAILED,
            lastMessage = message,
          ),
        )
        Result.failure()
      }
    }
  }
}
