package com.example.kernelman.thermal

import android.util.Log
import com.example.kernelman.cpu.CpuError
import com.example.kernelman.cpu.CpuException
import com.example.kernelman.cpu.RootShell
import com.example.kernelman.cpu.ShellResult
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ThermalApi {
  private const val tag = "ThermalApi"

  private val whitespaceRegex = Regex("\\s+")

  private val batchedTelemetryCommand = """
    while read -r line; do
      case "${'$'}line" in
        cpu*) echo "STAT|${'$'}line" ;;
        *) break ;;
      esac
    done < /proc/stat

    for p in /sys/devices/system/cpu/cpufreq/policy*; do
      [ -d "${'$'}p" ] || continue
      cur=""; min=""; max=""; gov=""; cpus=""
      read -r cur < "${'$'}p/scaling_cur_freq" 2>/dev/null
      read -r min < "${'$'}p/scaling_min_freq" 2>/dev/null
      read -r max < "${'$'}p/scaling_max_freq" 2>/dev/null
      read -r gov < "${'$'}p/scaling_governor" 2>/dev/null
      read -r cpus < "${'$'}p/related_cpus" 2>/dev/null
      echo "CPU|${'$'}{p##*/}|${'$'}cur|${'$'}min|${'$'}max|${'$'}gov|${'$'}cpus"
    done

    if [ -d /sys/class/kgsl/kgsl-3d0 ]; then
      gcur=""; gmax=""; gbusy=""
      read -r gcur < /sys/class/kgsl/kgsl-3d0/clock_mhz 2>/dev/null
      read -r gmax < /sys/class/kgsl/kgsl-3d0/max_clock_mhz 2>/dev/null
      read -r gbusy < /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage 2>/dev/null
      echo "GPU|kgsl|${'$'}gcur|${'$'}gmax|${'$'}gbusy"
    else
      for g in /sys/class/devfreq/*gpu* /sys/class/devfreq/*mali*; do
        [ -d "${'$'}g" ] || continue
        gcur=""; gmax=""
        read -r gcur < "${'$'}g/cur_freq" 2>/dev/null
        read -r gmax < "${'$'}g/max_freq" 2>/dev/null
        echo "GPU|devfreq|${'$'}gcur|${'$'}gmax|"
        break
      done
    fi

    while read -r k v _; do
      case "${'$'}k" in
        MemTotal:|MemAvailable:|SwapTotal:|SwapFree:) echo "MEM|${'$'}{k%:}|${'$'}v" ;;
      esac
    done < /proc/meminfo

    if [ -r /sys/block/zram0/mm_stat ]; then
      zstat=""
      read -r zstat < /sys/block/zram0/mm_stat 2>/dev/null
      [ -n "${'$'}zstat" ] && echo "ZRAM|${'$'}zstat"
    fi

    if [ -d /sys/class/power_supply/battery ]; then
      bcap=""; bstat=""; bvolt=""; bcurr=""; btemp=""; bfcc=""; uon=""
      read -r bcap < /sys/class/power_supply/battery/capacity 2>/dev/null
      read -r bstat < /sys/class/power_supply/battery/status 2>/dev/null
      read -r bvolt < /sys/class/power_supply/battery/voltage_now 2>/dev/null
      read -r bcurr < /sys/class/power_supply/battery/current_now 2>/dev/null
      read -r btemp < /sys/class/power_supply/battery/temp 2>/dev/null
      read -r bfcc < /sys/class/power_supply/battery/constant_charge_current 2>/dev/null
      read -r uon < /sys/class/power_supply/usb/online 2>/dev/null
      echo "BAT|${'$'}bcap|${'$'}bstat|${'$'}bvolt|${'$'}bcurr|${'$'}btemp|${'$'}bfcc|${'$'}uon"
    fi

    for tz in /sys/class/thermal/thermal_zone*; do
      [ -d "${'$'}tz" ] || continue
      t=""; v=""
      read -r t < "${'$'}tz/type" 2>/dev/null
      read -r v < "${'$'}tz/temp" 2>/dev/null
      [ -n "${'$'}t" ] && [ -n "${'$'}v" ] && echo "TZ|${'$'}{tz##*/}|${'$'}t|${'$'}v"
    done

    for ps in /sys/class/power_supply/*; do
      [ -f "${'$'}ps/temp" ] || continue
      v=""
      read -r v < "${'$'}ps/temp" 2>/dev/null
      [ -n "${'$'}v" ] && echo "PS|${'$'}{ps##*/}|${'$'}v"
    done

    for cd in /sys/class/thermal/cooling_device*; do
      [ -d "${'$'}cd" ] || continue
      t=""; cur=""; max=""
      read -r t < "${'$'}cd/type" 2>/dev/null
      read -r cur < "${'$'}cd/cur_state" 2>/dev/null
      read -r max < "${'$'}cd/max_state" 2>/dev/null
      [ -n "${'$'}t" ] && [ -n "${'$'}cur" ] && [ -n "${'$'}max" ] && echo "CD|${'$'}{cd##*/}|${'$'}t|${'$'}cur|${'$'}max"
    done

    true
  """.trimIndent()

  suspend fun readSnapshot(): ThermalSnapshot =
    try {
      val result = withContext(Dispatchers.IO) { runRoot(batchedTelemetryCommand) }
      ensureSuccess(result)
      withContext(Dispatchers.Default) { parseSnapshot(result.stdout) }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (exception: ThermalException) {
      logError("readSnapshot() failed error=${exception.error.summary}", exception)
      throw exception
    } catch (throwable: Throwable) {
      logError("readSnapshot() failed", throwable)
      throw ThermalException(ThermalError.Unknown(throwable), throwable)
    }

  suspend fun readOverlaySnapshot(
    selectedItems: Collection<OverlayMetricItem>,
    cachedPaths: OverlaySysfsPaths? = null,
  ): OverlaySnapshotResult = readOverlaySnapshot(selectedItems, cachedPaths, ::runRoot)

  internal suspend fun readOverlaySnapshot(
    selectedItems: Collection<OverlayMetricItem>,
    cachedPaths: OverlaySysfsPaths?,
    runner: suspend (String) -> ShellResult,
  ): OverlaySnapshotResult =
    try {
      val items = selectedItems.toSet()
      if (cachedPaths == null && requiresOverlayDiscovery(items)) {
        discoverOverlaySnapshot(items, runner)
      } else {
        val command = buildOverlayTargetedCommand(items, cachedPaths)
        val result = withContext(Dispatchers.IO) { runner(command) }
        ensureSuccess(result)
        if (cachedPaths != null && hasMissingCachedPath(result.stdout)) {
          logDebug("Cached overlay sysfs path missing; re-running discovery")
          discoverOverlaySnapshot(items, runner)
        } else {
          OverlaySnapshotResult(
            snapshot = parseSnapshot(result.stdout),
            paths = cachedPaths,
          )
        }
      }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (exception: ThermalException) {
      logError("readOverlaySnapshot() failed error=${exception.error.summary}", exception)
      throw exception
    } catch (throwable: Throwable) {
      logError("readOverlaySnapshot() failed", throwable)
      throw ThermalException(ThermalError.Unknown(throwable), throwable)
    }

  private suspend fun discoverOverlaySnapshot(
    items: Set<OverlayMetricItem>,
    runner: suspend (String) -> ShellResult,
  ): OverlaySnapshotResult {
    val command = buildOverlayDiscoveryCommand(items)
    val result = withContext(Dispatchers.IO) { runner(command) }
    ensureSuccess(result)
    return withContext(Dispatchers.Default) {
      val snapshot = parseSnapshot(result.stdout)
      val paths = resolveOverlayPaths(snapshot, result.stdout)
      OverlaySnapshotResult(snapshot = snapshot, paths = paths)
    }
  }

  internal fun requiresOverlayDiscovery(selectedItems: Collection<OverlayMetricItem>): Boolean =
    selectedItems.any { item ->
      item == OverlayMetricItem.CPU_TEMP ||
        item == OverlayMetricItem.GPU_TEMP ||
        item == OverlayMetricItem.BATTERY_TEMP ||
        item == OverlayMetricItem.BOARD_TEMP ||
        item == OverlayMetricItem.GPU_LOAD ||
        item == OverlayMetricItem.GPU_CLOCK
    }

  internal fun hasMissingCachedPath(raw: String): Boolean =
    raw.lineSequence().any { it.trimStart().startsWith("MISS|") }

  internal fun buildOverlayDiscoveryCommand(selectedItems: Collection<OverlayMetricItem>): String =
    buildString {
      val items = selectedItems.toSet()
      appendCpuLoadBlock(items)
      appendRamUsageBlock(items)
      appendLine(
        """
        if [ -d /sys/class/kgsl/kgsl-3d0 ]; then
          gcur=""; gbusy=""; hc=0; hb=0
          read -r gcur < /sys/class/kgsl/kgsl-3d0/clock_mhz 2>/dev/null
          read -r gbusy < /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage 2>/dev/null
          [ -n "${'$'}gcur" ] && hc=1
          [ -n "${'$'}gbusy" ] && hb=1
          echo "GPUPATH|kgsl|${'$'}hc|${'$'}hb"
          echo "GPU|kgsl|${'$'}gcur||${'$'}gbusy"
        else
          found_gpu=0
          for g in /sys/class/devfreq/*gpu* /sys/class/devfreq/*mali*; do
            [ -d "${'$'}g" ] || continue
            found_gpu=1
            gcur=""; hc=0
            read -r gcur < "${'$'}g/cur_freq" 2>/dev/null
            [ -n "${'$'}gcur" ] && hc=1
            echo "GPUPATH|devfreq|${'$'}g|${'$'}hc"
            echo "GPU|devfreq|${'$'}gcur||"
            break
          done
          [ "${'$'}found_gpu" -eq 0 ] && echo "GPUPATH|none"
        fi
        """.trimIndent(),
      )
      appendBatteryBlock(items, includePrimaryTemp = false)
      appendLine(
        """
        for tz in /sys/class/thermal/thermal_zone*; do
          [ -d "${'$'}tz" ] || continue
          t=""; v=""
          read -r t < "${'$'}tz/type" 2>/dev/null
          read -r v < "${'$'}tz/temp" 2>/dev/null
          [ -n "${'$'}t" ] && [ -n "${'$'}v" ] && echo "TZ|${'$'}{tz##*/}|${'$'}t|${'$'}v"
        done

        for ps in /sys/class/power_supply/*; do
          [ -f "${'$'}ps/temp" ] || continue
          v=""
          read -r v < "${'$'}ps/temp" 2>/dev/null
          [ -n "${'$'}v" ] && echo "PS|${'$'}{ps##*/}|${'$'}v"
        done
        """.trimIndent(),
      )
      append("true")
    }

  internal fun buildOverlayTargetedCommand(
    selectedItems: Collection<OverlayMetricItem>,
    cachedPaths: OverlaySysfsPaths?,
  ): String =
    buildString {
      val items = selectedItems.toSet()
      appendCpuLoadBlock(items)
      appendRamUsageBlock(items)

      when (val gpuPath = cachedPaths?.gpuPath) {
        is OverlayGpuPath.Kgsl -> {
          val readClock = OverlayMetricItem.GPU_CLOCK in items && gpuPath.hasClockMhz
          val readBusy = OverlayMetricItem.GPU_LOAD in items && gpuPath.hasBusyPercent
          if (readClock || readBusy) {
            appendLine("gcur=\"\"; gbusy=\"\"")
            if (readClock) {
              appendLine("read -r gcur < /sys/class/kgsl/kgsl-3d0/clock_mhz 2>/dev/null")
              appendLine("[ -z \"\$gcur\" ] && echo 'MISS|gpu_clock'")
            }
            if (readBusy) {
              appendLine("read -r gbusy < /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage 2>/dev/null")
              appendLine("[ -z \"\$gbusy\" ] && echo 'MISS|gpu_busy'")
            }
            appendLine("echo \"GPU|kgsl|\$gcur||\$gbusy\"")
          }
        }
        is OverlayGpuPath.Devfreq -> {
          if (OverlayMetricItem.GPU_CLOCK in items && gpuPath.hasCurFreq) {
            appendLine("gcur=\"\"")
            appendLine("read -r gcur < ${quote("${gpuPath.dirPath}/cur_freq")} 2>/dev/null")
            appendLine("if [ -n \"\$gcur\" ]; then")
            appendLine("  echo \"GPU|devfreq|\$gcur||\"")
            appendLine("else")
            appendLine("  echo 'MISS|gpu_clock'")
            appendLine("fi")
          }
        }
        OverlayGpuPath.None, null -> Unit
      }

      val hasBatBlock =
        OverlayMetricItem.BATTERY_PERCENT in items ||
          OverlayMetricItem.BATTERY_WATTS in items ||
          OverlayMetricItem.BYPASS_STATUS in items
      val wantBatTemp = OverlayMetricItem.BATTERY_TEMP in items
      val batSensors = if (wantBatTemp) cachedPaths?.batterySensors.orEmpty() else emptyList()
      val dedupPrimaryBatTemp = hasBatBlock && batSensors.any { it.id == "power_supply/battery" }

      if (hasBatBlock) {
        appendBatteryBlock(items, includePrimaryTemp = dedupPrimaryBatTemp)
      }

      val sensorsToRead =
        buildList {
          if (OverlayMetricItem.CPU_TEMP in items) addAll(cachedPaths?.cpuSensors.orEmpty())
          if (OverlayMetricItem.GPU_TEMP in items) addAll(cachedPaths?.gpuSensors.orEmpty())
          if (OverlayMetricItem.BOARD_TEMP in items) addAll(cachedPaths?.skinBoardSensors.orEmpty())
          if (wantBatTemp) {
            addAll(batSensors.filterNot { dedupPrimaryBatTemp && it.id == "power_supply/battery" })
          }
        }.distinctBy { it.id }

      sensorsToRead.forEach { sensor ->
        val prefix =
          if (sensor.source == ThermalSource.POWER_SUPPLY) {
            "PS|${sensor.name}|"
          } else {
            "TZ|${sensor.id}|${sensor.name}|"
          }
        appendLine("v=\"\"")
        appendLine("read -r v < ${quote(sensor.tempPath)} 2>/dev/null")
        appendLine("if [ -n \"\$v\" ]; then")
        appendLine("  echo ${quote(prefix)}\"\$v\"")
        appendLine("else")
        appendLine("  echo ${quote("MISS|${sensor.id}")}")
        appendLine("fi")
      }

      append("true")
    }

  internal fun resolveOverlayPaths(
    snapshot: ThermalSnapshot,
    raw: String,
  ): OverlaySysfsPaths {
    val activeSensors = snapshot.sensors.filter { !it.isPseudoSensor && !it.isInactive && it.celsius != null }
    val cpuSensors = activeSensors.filter { it.category == ThermalCategory.CPU }.mapNotNull(::toOverlaySensorPath)
    val gpuSensors = activeSensors.filter { it.category == ThermalCategory.GPU }.mapNotNull(::toOverlaySensorPath)

    val batteryActive = activeSensors.filter { it.category == ThermalCategory.BATTERY }
    val preferredBattery = ThermalClassifier.selectPreferredBatterySensor(batteryActive)?.let(::toOverlaySensorPath)
    val batterySensors = preferredBattery?.let(::listOf) ?: batteryActive.mapNotNull(::toOverlaySensorPath)

    val skinActive = activeSensors.filter { it.category == ThermalCategory.SKIN_BOARD }
    val preferredSkin = ThermalClassifier.selectPreferredSkinSensor(skinActive)?.let(::toOverlaySensorPath)
    val skinBoardSensors = preferredSkin?.let(::listOf) ?: skinActive.mapNotNull(::toOverlaySensorPath)

    return OverlaySysfsPaths(
      cpuSensors = cpuSensors,
      gpuSensors = gpuSensors,
      batterySensors = batterySensors,
      skinBoardSensors = skinBoardSensors,
      gpuPath = parseOverlayGpuPath(raw),
    )
  }

  private fun StringBuilder.appendCpuLoadBlock(items: Set<OverlayMetricItem>) {
    if (OverlayMetricItem.CPU_LOAD !in items) return
    appendLine(
      """
      line=""
      read -r line < /proc/stat 2>/dev/null
      case "${'$'}line" in
        cpu*) echo "STAT|${'$'}line" ;;
      esac
      """.trimIndent(),
    )
  }

  private fun StringBuilder.appendRamUsageBlock(items: Set<OverlayMetricItem>) {
    if (OverlayMetricItem.RAM_USAGE !in items) return
    appendLine(
      """
      mtot=""; mavail=""
      while read -r k v _; do
        case "${'$'}k" in
          MemTotal:) mtot="${'$'}v" ;;
          MemAvailable:) mavail="${'$'}v" ;;
        esac
        [ -n "${'$'}mtot" ] && [ -n "${'$'}mavail" ] && break
      done < /proc/meminfo
      [ -n "${'$'}mtot" ] && echo "MEM|MemTotal|${'$'}mtot"
      [ -n "${'$'}mavail" ] && echo "MEM|MemAvailable|${'$'}mavail"
      """.trimIndent(),
    )
  }

  private fun StringBuilder.appendBatteryBlock(
    items: Set<OverlayMetricItem>,
    includePrimaryTemp: Boolean,
  ) {
    val wantPercent = OverlayMetricItem.BATTERY_PERCENT in items
    val wantWatts = OverlayMetricItem.BATTERY_WATTS in items
    val wantBypass = OverlayMetricItem.BYPASS_STATUS in items
    if (!wantPercent && !wantWatts && !wantBypass) return

    appendLine("if [ -d /sys/class/power_supply/battery ]; then")
    appendLine("  bcap=\"\"; bstat=\"\"; bvolt=\"\"; bcurr=\"\"; btemp=\"\"; bfcc=\"\"; uon=\"\"")
    if (wantPercent) {
      appendLine("  read -r bcap < /sys/class/power_supply/battery/capacity 2>/dev/null")
    }
    if (wantWatts) {
      appendLine("  read -r bstat < /sys/class/power_supply/battery/status 2>/dev/null")
      appendLine("  read -r bvolt < /sys/class/power_supply/battery/voltage_now 2>/dev/null")
    }
    if (wantWatts || wantBypass) {
      appendLine("  read -r bcurr < /sys/class/power_supply/battery/current_now 2>/dev/null")
    }
    if (includePrimaryTemp) {
      appendLine("  read -r btemp < /sys/class/power_supply/battery/temp 2>/dev/null")
      appendLine("  if [ -n \"\$btemp\" ]; then")
      appendLine("    echo \"PS|battery|\$btemp\"")
      appendLine("  else")
      appendLine("    echo 'MISS|power_supply/battery'")
      appendLine("  fi")
    }
    if (wantBypass) {
      appendLine("  read -r bfcc < /sys/class/power_supply/battery/constant_charge_current 2>/dev/null")
      appendLine("  read -r uon < /sys/class/power_supply/usb/online 2>/dev/null")
    }
    appendLine("  echo \"BAT|\$bcap|\$bstat|\$bvolt|\$bcurr|\$btemp|\$bfcc|\$uon\"")
    if (includePrimaryTemp) {
      appendLine("else")
      appendLine("  echo 'MISS|power_supply/battery'")
    }
    appendLine("fi")
  }

  private fun parseOverlayGpuPath(raw: String): OverlayGpuPath {
    val line =
      raw.lineSequence()
        .map(String::trim)
        .firstOrNull { it.startsWith("GPUPATH|") }
        ?: return OverlayGpuPath.None
    val parts = line.split('|')
    return when (parts.getOrNull(1)?.trim()) {
      "kgsl" -> {
        if (parts.size >= 4) {
          OverlayGpuPath.Kgsl(
            hasClockMhz = parts[2].trim() == "1",
            hasBusyPercent = parts[3].trim() == "1",
          )
        } else {
          OverlayGpuPath.None
        }
      }
      "devfreq" -> {
        val dir = parts.getOrNull(2)?.trim().orEmpty()
        if (parts.size >= 4 && dir.startsWith("/sys/class/devfreq/") && !dir.contains("..")) {
          OverlayGpuPath.Devfreq(
            dirPath = dir,
            hasCurFreq = parts[3].trim() == "1",
          )
        } else {
          OverlayGpuPath.None
        }
      }
      else -> OverlayGpuPath.None
    }
  }

  private fun toOverlaySensorPath(sensor: ThermalSensor): OverlaySensorPath? =
    when (sensor.source) {
      ThermalSource.THERMAL_ZONE ->
        if (sensor.id.startsWith("thermal_zone") && '/' !in sensor.id) {
          OverlaySensorPath(
            id = sensor.id,
            name = sensor.name,
            source = sensor.source,
            tempPath = "/sys/class/thermal/${sensor.id}/temp",
          )
        } else {
          null
        }
      ThermalSource.POWER_SUPPLY -> {
        val supply = sensor.id.removePrefix("power_supply/")
        if (sensor.id.startsWith("power_supply/") && supply.isNotEmpty() && '/' !in supply) {
          OverlaySensorPath(
            id = sensor.id,
            name = sensor.name,
            source = sensor.source,
            tempPath = "/sys/class/power_supply/$supply/temp",
          )
        } else {
          null
        }
      }
      ThermalSource.HWMON -> null
    }

  internal fun parseSnapshot(
    raw: String,
    timestampMs: Long = System.currentTimeMillis(),
  ): ThermalSnapshot {
    var cpuTotalCounters: CpuStatCounters? = null
    val cpuClusters = mutableListOf<CpuClusterStat>()
    var gpu: GpuLiveStat? = null
    var memTotalKb: Long? = null
    var memAvailableKb: Long? = null
    var swapTotalKb: Long? = null
    var swapFreeKb: Long? = null
    var zram: ZramLiveStat? = null
    var battery: BatteryLiveStat? = null
    val sensors = mutableListOf<ThermalSensor>()
    val coolingDevices = mutableListOf<CoolingState>()

    raw.lineSequence().forEach { rawLine ->
      val line = rawLine.trim()
      if (line.isEmpty()) return@forEach
      val parts = line.split('|')
      when (parts.firstOrNull()) {
        "STAT" -> {
          if (parts.size >= 2 && cpuTotalCounters == null) {
            cpuTotalCounters = parseAggregateCpuStat(parts[1])
          }
        }
        "CPU" -> {
          if (parts.size >= 7) {
            cpuClusters +=
              CpuClusterStat(
                policyName = parts[1].trim(),
                curFreqKhz = parts[2].trim().toLongOrNull(),
                minFreqKhz = parts[3].trim().toLongOrNull(),
                maxFreqKhz = parts[4].trim().toLongOrNull(),
                governor = parts[5].trim().ifBlank { null },
                relatedCpus = parts[6].trim().ifBlank { null },
              )
          }
        }
        "GPU" -> {
          if (parts.size >= 5) {
            gpu = parseGpuStat(parts)
          }
        }
        "MEM" -> {
          if (parts.size >= 3) {
            val valueKb = parts[2].trim().toLongOrNull()
            when (parts[1].trim()) {
              "MemTotal" -> memTotalKb = valueKb
              "MemAvailable" -> memAvailableKb = valueKb
              "SwapTotal" -> swapTotalKb = valueKb
              "SwapFree" -> swapFreeKb = valueKb
            }
          }
        }
        "ZRAM" -> {
          if (parts.size >= 2) {
            zram = parseZramStat(parts[1])
          }
        }
        "BAT" -> {
          if (parts.size >= 6) {
            battery = parseBatteryStat(parts)
          }
        }
        "TZ" -> {
          if (parts.size >= 4) {
            parseSensor(
              id = parts[1].trim(),
              name = parts[2].trim(),
              rawStr = parts[3].trim(),
              source = ThermalSource.THERMAL_ZONE,
            )?.let { sensors += it }
          }
        }
        "PS" -> {
          if (parts.size >= 3) {
            val supplyName = parts[1].trim()
            parseSensor(
              id = "power_supply/$supplyName",
              name = supplyName,
              rawStr = parts[2].trim(),
              source = ThermalSource.POWER_SUPPLY,
            )?.let { sensors += it }
          }
        }
        "HWMON" -> {
          if (parts.size >= 4) {
            parseSensor(
              id = parts[1].trim(),
              name = parts[2].trim(),
              rawStr = parts[3].trim(),
              source = ThermalSource.HWMON,
            )?.let { sensors += it }
          }
        }
        "CD" -> {
          if (parts.size >= 5) {
            val curState = parts[3].trim().toIntOrNull()
            val maxState = parts[4].trim().toIntOrNull()
            if (curState != null && maxState != null) {
              coolingDevices +=
                CoolingState(
                  id = parts[1].trim(),
                  type = parts[2].trim(),
                  curState = curState,
                  maxState = maxState,
                )
            }
          }
        }
      }
    }

    val memory =
      memTotalKb?.let { total ->
        MemoryLiveStat(
          totalKb = total,
          availableKb = memAvailableKb ?: 0L,
          swapTotalKb = swapTotalKb ?: 0L,
          swapFreeKb = swapFreeKb ?: 0L,
        )
      }

    return ThermalSnapshot(
      sensors = sensors,
      coolingDevices = coolingDevices,
      summary = ThermalClassifier.computeSummary(sensors),
      cpuTotalCounters = cpuTotalCounters,
      cpuClusters = cpuClusters,
      gpu = gpu,
      memory = memory,
      zram = zram,
      battery = battery,
      timestampMs = timestampMs,
    )
  }

  private fun parseAggregateCpuStat(statLine: String): CpuStatCounters? {
    val tokens = statLine.trim().split(whitespaceRegex)
    if (tokens.firstOrNull() != "cpu" || tokens.size < 5) return null
    val counters = tokens.drop(1).mapNotNull { it.toLongOrNull() }
    if (counters.size < 4) return null
    val total = counters.sum()
    val idle = counters[3] + (counters.getOrNull(4) ?: 0L)
    val busy = (total - idle).coerceAtLeast(0L)
    return CpuStatCounters(busy = busy, total = total)
  }

  private fun parseGpuStat(parts: List<String>): GpuLiveStat? {
    val source = parts[1].trim()
    val curRaw = parts[2].trim().toDoubleOrNull()
    val maxRaw = parts[3].trim().toDoubleOrNull()
    val busyRaw = parts[4].replace("%", "").trim().toFloatOrNull()?.coerceIn(0f, 100f)

    if (curRaw == null && maxRaw == null && busyRaw == null) return null

    return if (source == "kgsl") {
      GpuLiveStat(
        source = source,
        curFreqMhz = curRaw,
        maxFreqMhz = maxRaw,
        busyPercent = busyRaw,
      )
    } else {
      GpuLiveStat(
        source = source,
        curFreqMhz = curRaw?.let(::normalizeDevfreqToMhz),
        maxFreqMhz = maxRaw?.let(::normalizeDevfreqToMhz),
        busyPercent = busyRaw,
      )
    }
  }

  private fun normalizeDevfreqToMhz(raw: Double): Double =
    when {
      raw >= 10_000_000.0 -> raw / 1_000_000.0
      raw >= 10_000.0 -> raw / 1_000.0
      else -> raw
    }

  private fun parseZramStat(rawStat: String): ZramLiveStat? {
    val fields = rawStat.trim().split(whitespaceRegex)
    if (fields.size < 3) return null
    val orig = fields[0].toLongOrNull() ?: return null
    val compr = fields[1].toLongOrNull() ?: return null
    val memUsed = fields[2].toLongOrNull() ?: return null
    return ZramLiveStat(
      origDataSizeBytes = orig,
      comprDataSizeBytes = compr,
      memUsedTotalBytes = memUsed,
    )
  }

  private fun parseBatteryStat(parts: List<String>): BatteryLiveStat {
    val capacity = parts[1].trim().toIntOrNull()
    val status = parts[2].trim().ifBlank { null }
    val voltageVolts = parts[3].trim().toLongOrNull()?.let { it / 1_000_000.0 }
    val rawCurrentUa = parts[4].trim().toLongOrNull()
    val currentAmps =
      rawCurrentUa?.let { raw ->
        if (abs(raw) < 20_000L) raw / 1_000.0 else raw / 1_000_000.0
      }
    val powerWatts =
      if (voltageVolts != null && currentAmps != null) {
        val magnitude = abs(voltageVolts * currentAmps)
        when {
          status.equals("Charging", ignoreCase = true) -> magnitude
          status.equals("Discharging", ignoreCase = true) -> -magnitude
          status.equals("Full", ignoreCase = true) && abs(currentAmps) < 0.01 -> 0.0
          else -> voltageVolts * currentAmps
        }
      } else {
        null
      }
    val tempCelsius = parts[5].trim().toLongOrNull()?.let { it / 10.0 }
    val constantChargeCurrentUa = parts.getOrNull(6)?.trim()?.toLongOrNull()
    val usbOnline = parts.getOrNull(7)?.trim()?.toIntOrNull()?.let { it == 1 }

    return BatteryLiveStat(
      capacityPercent = capacity,
      status = status,
      voltageVolts = voltageVolts,
      currentAmps = currentAmps,
      powerWatts = powerWatts,
      tempCelsius = tempCelsius,
      usbOnline = usbOnline,
      constantChargeCurrentUa = constantChargeCurrentUa,
      rawCurrentUa = rawCurrentUa,
    )
  }

  private fun parseSensor(
    id: String,
    name: String,
    rawStr: String,
    source: ThermalSource,
  ): ThermalSensor? {
    if (id.isBlank() || name.isBlank()) return null
    val rawValue = rawStr.toLongOrNull() ?: return null
    val pseudo = ThermalClassifier.isPseudoSensor(name)
    val celsius = ThermalClassifier.normalizeTemperature(rawValue, source, pseudo)
    val inactive = ThermalClassifier.isInactiveReading(celsius, rawValue, pseudo)
    val category = ThermalClassifier.classifyCategory(name, source)
    return ThermalSensor(
      id = id,
      name = name,
      source = source,
      category = category,
      rawValue = rawValue,
      celsius = celsius,
      isPseudoSensor = pseudo,
      isInactive = inactive,
    )
  }

  private suspend fun runRoot(command: String): ShellResult =
    try {
      RootShell.run(command, logOutput = false)
    } catch (exception: CpuException) {
      when (exception.error) {
        CpuError.RootUnavailable -> throw ThermalException(ThermalError.RootUnavailable, exception)
        else -> throw ThermalException(ThermalError.Unknown(exception), exception)
      }
    }

  private fun ensureSuccess(result: ShellResult) {
    if (result.exitCode != 0) {
      throw ThermalException(
        ThermalError.RootCommandFailed(
          command = result.command,
          exitCode = result.exitCode,
          stderr = result.stderr,
        ),
      )
    }
  }

  private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

  private fun logDebug(message: String) {
    runCatching { Log.d(tag, message) }
  }

  private fun logError(message: String, throwable: Throwable) {
    runCatching { Log.e(tag, message, throwable) }
  }
}
