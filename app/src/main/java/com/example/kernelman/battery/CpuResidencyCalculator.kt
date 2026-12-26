package com.example.kernelman.battery

import com.example.kernelman.cpu.CpuClusters
import kotlin.math.ceil

/** Condenses cpufreq's `time_in_state` for one cycle into a few numbers per CPU cluster. */
object CpuResidencyCalculator {
  private const val MAX_TOP_FREQUENCIES = 5
  private const val HIGH_BAND_FRACTION = 0.25

  fun build(timeInState: Map<String, Map<Long, Long>>, samples: List<TelemetrySample>): List<ClusterFreqResidency> =
    CpuClusters.sort(timeInState.keys).mapNotNull { policy ->
      val times = timeInState.getValue(policy)
      val totalMs = times.values.sum()
      if (totalMs <= 0L) return@mapNotNull null
      val clocks = times.keys.sorted()
      val highBand = clocks.takeLast(ceil(clocks.size * HIGH_BAND_FRACTION).toInt())
      val readings = samples.filter(TelemetrySample::screenOn).mapNotNull { it.cpuMinFreqsKhz[policy] }

      fun share(ms: Long) = ms * 100.0 / totalMs
      ClusterFreqResidency(
        policyName = policy,
        totalMs = totalMs,
        lowestFreqKhz = clocks.first(),
        avgFreqMhz = times.entries.sumOf { (khz, ms) -> khz / 1_000.0 * ms } / totalMs,
        highBandPct = share(highBand.sumOf { times.getValue(it) }),
        minPinnedPct = if (readings.isEmpty()) null else readings.count { it >= clocks.first() * 2 } * 100.0 / readings.size,
        topFrequencies =
          times.entries
            .filter { it.value > 0L }
            .sortedByDescending { it.value }
            .take(MAX_TOP_FREQUENCIES)
            .map { (khz, ms) -> FreqShare(khz, share(ms)) },
      )
    }
}
