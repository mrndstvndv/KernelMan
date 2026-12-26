package com.example.kernelman.powerhint

import android.util.Log
import com.example.kernelman.cpu.CpuPolicy
import com.example.kernelman.cpu.RootShell
import com.example.kernelman.cpu.ShellResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Overrides the ROM's `powerhint.json` with a bind mount and reloads PowerHAL, without touching any partition.
 * A reboot, or [restoreStock], always brings the original back.
 */
object TouchBoostApi {
  private const val tag = "TouchBoostApi"
  private const val CONFIG_PATH = "/vendor/etc/powerhint.json"
  private const val STAGED_PATH = "/dev/.kernelman_powerhint.json"
  private const val STOCK_CACHE_PATH = "/dev/.kernelman_powerhint_stock.json"
  private const val SERVICE = "vendor.power-hal-aidl"
  private const val CONFIG_CONTEXT = "u:object_r:vendor_configs_file:s0"

  /** A single shell argument may not exceed 128 KiB. */
  private const val MAX_CONFIG_BYTES = 120_000
  private const val DONE = "KM_OK"

  // The app and the boot worker may both get here; interleaved mounts would lose track of the stock file.
  private val mutex = Mutex()

  // Never `exit` in these scripts: they run inside the app's one long-lived root shell.
  private const val HELPERS =
    """
    km_mounted() { grep -q ' $CONFIG_PATH ' /proc/mounts; }
    km_unmount() {
      n=0
      while km_mounted && [ "${'$'}n" -lt 8 ]; do umount $CONFIG_PATH 2>/dev/null || true; n=${'$'}((n + 1)); done
      ! km_mounted
    }
    km_label() { chmod 0644 "${'$'}1" && chcon $CONFIG_CONTEXT "${'$'}1"; }
    km_pid() { getprop init.svc_debug_pid.$SERVICE; }
    km_running() { [ "${'$'}(getprop init.svc.$SERVICE)" = running ]; }
    km_restart() {
      old=${'$'}(km_pid)
      # Absolute, because some shells alias `stop` to `kill -STOP`.
      /system/bin/stop $SERVICE && /system/bin/start $SERVICE
      n=0
      while [ "${'$'}n" -lt 15 ]; do
        new=${'$'}(km_pid)
        if km_running && { [ -z "${'$'}new" ] || [ "${'$'}new" != "${'$'}old" ]; }; then
          # A service that dislikes its configuration starts and then crashes, so look twice.
          sleep 0.5
          km_running && [ "${'$'}(km_pid)" = "${'$'}new" ] && return 0
        fi
        sleep 0.1
        n=${'$'}((n + 1))
      done
      return 1
    }
    """

  /** Keeps a pristine copy of the ROM's file, looking underneath an existing mount only when there is no copy yet. */
  private const val CACHE_STOCK =
    """
    km_cache_stock() {
      if ! km_mounted; then
        cp $CONFIG_PATH $STOCK_CACHE_PATH && km_label $STOCK_CACHE_PATH
        return
      fi
      [ -s $STOCK_CACHE_PATH ] && return 0
      cat $CONFIG_PATH > $STAGED_PATH.active && km_label $STAGED_PATH.active || return 1
      km_unmount || return 1
      cp $CONFIG_PATH $STOCK_CACHE_PATH && km_label $STOCK_CACHE_PATH
      cached=${'$'}?
      mv -f $STAGED_PATH.active $STAGED_PATH && mount --bind $STAGED_PATH $CONFIG_PATH
      return ${'$'}cached
    }
    """

  private data class Probe(val stockRaw: String, val activeRaw: String, val isMounted: Boolean)

  /** Reports whether this phone's touch boost can be controlled and what is in effect right now. */
  suspend fun inspect(cpuPolicies: List<CpuPolicy>): TouchBoostSupportState =
    mutex.withLock {
      try {
        val probe = probe(cpuPolicies)
        val stock = TouchBoostPatcher.parse(probe.stockRaw, cpuPolicies)
        val active = TouchBoostPatcher.parse(probe.activeRaw, cpuPolicies, isStock = false)
        val overridden = probe.isMounted && !TouchBoostPatcher.isSameContent(probe.stockRaw, probe.activeRaw)
        TouchBoostSupportState.Supported(
          stockSummary = TouchBoostPatcher.summarize(stock, cpuPolicies),
          activeConfig =
            if (overridden) {
              TouchBoostPatcher.describe(active, stock, cpuPolicies)
            } else {
              TouchBoostPatcher.configFor(TouchBoostPreset.STOCK, stock, cpuPolicies)
            },
          isOverridden = overridden,
          stock = stock,
          policies = cpuPolicies,
        )
      } catch (exception: TouchBoostException) {
        Log.i(tag, "Touch Boost unavailable: ${exception.error.summary}")
        TouchBoostSupportState.Unsupported(exception.error.summary)
      }
    }

  /**
   * Applies [config] and waits until PowerHAL has accepted it. If PowerHAL refuses, the stock file is put back
   * before this throws, so the phone is never left without a power service.
   */
  suspend fun apply(config: TouchBoostConfig, cpuPolicies: List<CpuPolicy>) {
    if (config.preset == TouchBoostPreset.STOCK) {
      restoreStock()
      return
    }
    mutex.withLock {
      val probe = probe(cpuPolicies)
      val patched = TouchBoostPatcher.patch(probe.stockRaw, config, cpuPolicies)
      if (patched.toByteArray().size > MAX_CONFIG_BYTES) throw TouchBoostException(TouchBoostError.InvalidConfig("the file is too large"))
      // Reapplying a profile shouldn't restart PowerHAL for nothing.
      if (probe.isMounted && TouchBoostPatcher.isSameContent(probe.activeRaw, patched)) return@withLock

      stage(patched)
      val mounted =
        script(
          """
          km_unmount && mv -f $STAGED_PATH.new $STAGED_PATH && mount --bind $STAGED_PATH $CONFIG_PATH && km_mounted && echo $DONE
          """,
        )
      if (!mounted.succeeded) {
        script("km_unmount")
        // Something may have been mounted before, in which case PowerHAL still runs with that file loaded.
        if (probe.isMounted) script("km_restart")
        throw TouchBoostException(TouchBoostError.CommandFailed("replacing the configuration", mounted.stderr))
      }
      if (!script("km_restart && echo $DONE").succeeded) {
        Log.e(tag, "PowerHAL did not come back with the patched configuration; restoring stock")
        val restored = script("km_unmount && km_restart && echo $DONE").succeeded
        throw TouchBoostException(TouchBoostError.ServiceDidNotRestart(stockRestored = restored))
      }
      Log.i(tag, "Touch Boost ${config.preset} applied")
    }
  }

  /** Removes the override, if there is one, and reloads the ROM's own configuration. */
  suspend fun restoreStock() {
    mutex.withLock {
      if (!script("km_mounted && echo $DONE").succeeded) return@withLock
      val unmounted = script("km_unmount && echo $DONE")
      if (!unmounted.succeeded) throw TouchBoostException(TouchBoostError.CommandFailed("restoring the stock configuration", unmounted.stderr))
      if (!script("km_restart && echo $DONE").succeeded) throw TouchBoostException(TouchBoostError.ServiceDidNotRestart(stockRestored = false))
      script("rm -f $STAGED_PATH")
      Log.i(tag, "Stock Touch Boost restored")
    }
  }

  private suspend fun probe(cpuPolicies: List<CpuPolicy>): Probe {
    if (cpuPolicies.isEmpty()) throw TouchBoostException(TouchBoostError.Unsupported("No CPU policies are available."))
    val facts =
      script(
        """
        [ -r $CONFIG_PATH ] && echo KM_FILE
        [ -n "${'$'}(getprop init.svc.$SERVICE)" ] && echo KM_SERVICE
        km_mounted && echo KM_MOUNTED
        """,
      ).stdout.lines()
    if ("KM_FILE" !in facts) throw TouchBoostException(TouchBoostError.Unsupported("This ROM has no $CONFIG_PATH."))
    if ("KM_SERVICE" !in facts) throw TouchBoostException(TouchBoostError.Unsupported("This ROM does not use the $SERVICE service."))

    val cached = script("$CACHE_STOCK\nkm_cache_stock && echo $DONE")
    if (!cached.succeeded) throw TouchBoostException(TouchBoostError.CommandFailed("saving the stock configuration", cached.stderr))
    val isMounted = "KM_MOUNTED" in facts
    val stockRaw = script("cat $STOCK_CACHE_PATH").stdout
    return Probe(stockRaw = stockRaw, activeRaw = if (isMounted) script("cat $CONFIG_PATH").stdout else stockRaw, isMounted = isMounted)
  }

  /** Writes the new file next to the live one and reads it back, so a short write can never be mounted. */
  private suspend fun stage(content: String) {
    val quoted = "'" + content.replace("'", "'\\''") + "'"
    val written = script("printf '%s\\n' $quoted > $STAGED_PATH.new && km_label $STAGED_PATH.new && echo $DONE")
    if (!written.succeeded) throw TouchBoostException(TouchBoostError.CommandFailed("writing the configuration", written.stderr))
    if (!TouchBoostPatcher.isSameContent(script("cat $STAGED_PATH.new").stdout, content)) {
      script("rm -f $STAGED_PATH.new")
      throw TouchBoostException(TouchBoostError.CommandFailed("writing the configuration", "the staged file is incomplete"))
    }
  }

  private suspend fun script(body: String): ShellResult = RootShell.run("$HELPERS\n${body.trimIndent()}", logOutput = false)

  private val ShellResult.succeeded: Boolean
    get() = stdout.lines().lastOrNull() == DONE
}
