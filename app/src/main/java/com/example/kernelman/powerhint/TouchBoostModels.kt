package com.example.kernelman.powerhint

import com.example.kernelman.cpu.CpuPolicy
import kotlinx.serialization.Serializable

enum class TouchBoostPreset(val label: String) {
  STOCK("Stock"),
  BALANCED("Balanced"),
  LIGHT("Light"),
  OFF("Off"),
  CUSTOM("Custom"),
}

/** What the phone does to the CPU while the screen is being touched. */
@Serializable
data class TouchBoostConfig(
  val preset: TouchBoostPreset = TouchBoostPreset.STOCK,
  /** Lowest clock each policy may drop to during a touch; 0 or a missing policy means no floor. */
  val clusterMinFreqKhz: Map<String, Long> = emptyMap(),
  /** Whether touches may still trigger the scheduler's own boost (`walt/sched_boost`). */
  val schedBoostEnabled: Boolean = false,
)

/** The parts of `powerhint.json` that decide what a touch does. */
data class ParsedPowerHintInfo(
  val cpuMinFreqNode: String,
  val schedBoostNode: String? = null,
  val ddrMinFreqNode: String? = null,
  /** `cpu_min_freq` requested by `INTERACTION`, per CPU, in the file's own order. */
  val interactionCpuFloorsKhz: Map<Int, Long> = emptyMap(),
  /** The same floors per CPU policy. */
  val clusterFloorsKhz: Map<String, Long> = emptyMap(),
  /** Raw `sched_boost` value requested by `INTERACTION`, or null when touches leave it alone. */
  val schedBoostValue: String? = null,
) {
  val schedBoostEnabled: Boolean
    get() = schedBoostValue != null && schedBoostValue.trim() != "0"
}

sealed interface TouchBoostSupportState {
  data class Supported(
    /** One line describing what the ROM does on every touch. */
    val stockSummary: String,
    val activeConfig: TouchBoostConfig,
    /** True while something other than the ROM's own file is in effect. */
    val isOverridden: Boolean,
    val stock: ParsedPowerHintInfo,
    val policies: List<CpuPolicy>,
  ) : TouchBoostSupportState

  data class Unsupported(val reason: String) : TouchBoostSupportState
}

sealed interface TouchBoostError {
  val summary: String

  data class Unsupported(val reason: String) : TouchBoostError {
    override val summary = reason
  }

  data class InvalidConfig(val reason: String) : TouchBoostError {
    override val summary = "Touch Boost could not be prepared: $reason"
  }

  data class CommandFailed(val step: String, val detail: String) : TouchBoostError {
    override val summary = "Touch Boost failed while $step" + if (detail.isBlank()) "." else ": $detail"
  }

  data class ServiceDidNotRestart(val stockRestored: Boolean) : TouchBoostError {
    override val summary =
      if (stockRestored) {
        "The power service rejected the Touch Boost change, so the stock behaviour was restored."
      } else {
        "The power service did not come back after the Touch Boost change. Restart the phone to recover."
      }
  }
}

class TouchBoostException(val error: TouchBoostError, cause: Throwable? = null) : Exception(error.summary, cause)
