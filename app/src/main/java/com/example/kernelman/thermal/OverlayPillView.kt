package com.example.kernelman.thermal

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import com.example.kernelman.R
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

@ColorInt internal const val OVERLAY_COLOR_BG = 0xB8000000.toInt()
@ColorInt internal const val OVERLAY_COLOR_WHITE = 0xFFFFFFFF.toInt()
@ColorInt internal const val OVERLAY_COLOR_MUTED = 0xFFB0BEC5.toInt()
@ColorInt internal const val OVERLAY_COLOR_WARM = 0xFFFFCA28.toInt()
@ColorInt internal const val OVERLAY_COLOR_HOT = 0xFFFF6E6E.toInt()
@ColorInt internal const val OVERLAY_COLOR_BYPASS = 0xFF4ADE80.toInt()
@ColorInt internal const val OVERLAY_COLOR_USB = 0xFF60A5FA.toInt()

internal enum class OverlayIconType {
  CPU,
  GPU,
  RAM,
  BATTERY,
  BOARD,
  POWER,
}

internal data class OverlayUiState(
  val snapshot: ThermalSnapshot? = null,
  val cpuUsagePercent: Float? = null,
  val selectedItems: List<OverlayMetricItem> = DefaultOverlayItems,
  val textSizeSp: Float = DefaultOverlayTextSizeSp,
  val useFahrenheit: Boolean = false,
  val intervalMs: Long = DefaultOverlayIntervalMs,
  val errorSummary: String? = null,
)

internal data class ResolvedOverlayEntry(
  val item: OverlayMetricItem,
  val icon: OverlayIconType,
  val value: String,
  @param:ColorInt @get:ColorInt val colorArgb: Int,
)

internal sealed interface OverlayRenderModel {
  data class Status(val message: String) : OverlayRenderModel

  data class Metrics(val entries: List<ResolvedOverlayEntry>) : OverlayRenderModel
}

internal data class OverlayLayoutKey(
  val items: List<OverlayMetricItem>,
  val textSizeSp: Float,
  val useFahrenheit: Boolean,
)

internal data class OverlaySlotMutation(
  val index: Int,
  val textChanged: Boolean,
  val colorChanged: Boolean,
)

internal sealed interface OverlayDiffAction {
  data object NoOp : OverlayDiffAction

  data class RenderStatus(
    val message: String,
    val rebuildLayout: Boolean,
  ) : OverlayDiffAction

  data class RebuildMetrics(val entries: List<ResolvedOverlayEntry>) : OverlayDiffAction

  data class PatchMetrics(val mutations: List<OverlaySlotMutation>) : OverlayDiffAction
}

internal fun buildOverlayRenderModel(state: OverlayUiState): OverlayRenderModel {
  val snapshot = state.snapshot
    ?: return OverlayRenderModel.Status(state.errorSummary ?: "Reading temps…")
  val entries = resolveOverlayEntries(snapshot, state)
  return if (entries.isEmpty()) {
    OverlayRenderModel.Status(state.errorSummary ?: "No active sensors")
  } else {
    OverlayRenderModel.Metrics(entries)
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
            item = item,
            icon = OverlayIconType.CPU,
            value = formatCompactTemperature(it.celsius, state.useFahrenheit),
            colorArgb = overlaySeverityColorArgb(it.celsius, ThermalCategory.CPU),
          )
        }
      OverlayMetricItem.CPU_LOAD ->
        state.cpuUsagePercent?.let { usage ->
          ResolvedOverlayEntry(
            item = item,
            icon = OverlayIconType.CPU,
            value = String.format(Locale.US, "%.0f%%", usage),
            colorArgb = OVERLAY_COLOR_WHITE,
          )
        } ?: ResolvedOverlayEntry(
          item = item,
          icon = OverlayIconType.CPU,
          value = "—",
          colorArgb = OVERLAY_COLOR_MUTED,
        )
      OverlayMetricItem.GPU_TEMP ->
        snapshot.summary.gpu?.let {
          ResolvedOverlayEntry(
            item = item,
            icon = OverlayIconType.GPU,
            value = formatCompactTemperature(it.celsius, state.useFahrenheit),
            colorArgb = overlaySeverityColorArgb(it.celsius, ThermalCategory.GPU),
          )
        }
      OverlayMetricItem.GPU_LOAD ->
        snapshot.gpu?.busyPercent?.let { busy ->
          ResolvedOverlayEntry(
            item = item,
            icon = OverlayIconType.GPU,
            value = String.format(Locale.US, "%.0f%%", busy),
            colorArgb = OVERLAY_COLOR_WHITE,
          )
        }
      OverlayMetricItem.GPU_CLOCK ->
        snapshot.gpu?.curFreqMhz?.let { mhz ->
          ResolvedOverlayEntry(
            item = item,
            icon = OverlayIconType.GPU,
            value = String.format(Locale.US, "%.0fMHz", mhz),
            colorArgb = OVERLAY_COLOR_WHITE,
          )
        }
      OverlayMetricItem.RAM_USAGE ->
        snapshot.memory?.usedPercent?.let { usedPct ->
          ResolvedOverlayEntry(
            item = item,
            icon = OverlayIconType.RAM,
            value = String.format(Locale.US, "%.0f%%", usedPct),
            colorArgb = OVERLAY_COLOR_WHITE,
          )
        }
      OverlayMetricItem.BATTERY_TEMP ->
        batTemp?.let {
          ResolvedOverlayEntry(
            item = item,
            icon = OverlayIconType.BATTERY,
            value = formatCompactTemperature(it, state.useFahrenheit),
            colorArgb = overlaySeverityColorArgb(it, ThermalCategory.BATTERY),
          )
        }
      OverlayMetricItem.BOARD_TEMP ->
        snapshot.summary.skinBoard?.let {
          ResolvedOverlayEntry(
            item = item,
            icon = OverlayIconType.BOARD,
            value = formatCompactTemperature(it.celsius, state.useFahrenheit),
            colorArgb = overlaySeverityColorArgb(it.celsius, ThermalCategory.SKIN_BOARD),
          )
        }
      OverlayMetricItem.BATTERY_WATTS ->
        snapshot.battery?.powerWatts?.let { w ->
          val sign = if (w > 0.05) "+" else if (w < -0.05) "-" else ""
          ResolvedOverlayEntry(
            item = item,
            icon = OverlayIconType.POWER,
            value = String.format(Locale.US, "%s%.1fW", sign, abs(w)),
            colorArgb = OVERLAY_COLOR_MUTED,
          )
        }
      OverlayMetricItem.BATTERY_PERCENT ->
        snapshot.battery?.capacityPercent?.let { pct ->
          ResolvedOverlayEntry(
            item = item,
            icon = OverlayIconType.BATTERY,
            value = "$pct%",
            colorArgb = OVERLAY_COLOR_WHITE,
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
                item = item,
                icon = OverlayIconType.POWER,
                value = "BYP ${currentMa ?: 0}mA",
                colorArgb = OVERLAY_COLOR_BYPASS,
              )
            usbOnline ->
              ResolvedOverlayEntry(
                item = item,
                icon = OverlayIconType.POWER,
                value = formattedCurrent,
                colorArgb = OVERLAY_COLOR_USB,
              )
            else ->
              ResolvedOverlayEntry(
                item = item,
                icon = OverlayIconType.POWER,
                value = formattedCurrent,
                colorArgb = OVERLAY_COLOR_MUTED,
              )
          }
        }
    }
  }
}

internal fun stableMetricWidthSample(
  item: OverlayMetricItem,
  value: String,
  useFahrenheit: Boolean,
): String =
  when (item) {
    OverlayMetricItem.CPU_TEMP,
    OverlayMetricItem.GPU_TEMP,
    OverlayMetricItem.BATTERY_TEMP,
    OverlayMetricItem.BOARD_TEMP,
    -> if (useFahrenheit) "188.8°F" else "88.8°C"
    OverlayMetricItem.CPU_LOAD,
    OverlayMetricItem.GPU_LOAD,
    OverlayMetricItem.RAM_USAGE,
    OverlayMetricItem.BATTERY_PERCENT,
    -> "100%"
    OverlayMetricItem.GPU_CLOCK -> "1000MHz"
    OverlayMetricItem.BATTERY_WATTS -> "+18.8W"
    OverlayMetricItem.BYPASS_STATUS -> if (value.startsWith("BYP ")) "BYP 888mA" else "-888mA"
  }

internal fun computeOverlayDiff(
  previousModel: OverlayRenderModel?,
  previousTextSizeSp: Float?,
  previousUseFahrenheit: Boolean?,
  nextModel: OverlayRenderModel,
  nextTextSizeSp: Float,
  nextUseFahrenheit: Boolean,
): OverlayDiffAction {
  if (previousModel == nextModel &&
    previousTextSizeSp == nextTextSizeSp &&
    previousUseFahrenheit == nextUseFahrenheit
  ) {
    return OverlayDiffAction.NoOp
  }

  return when (nextModel) {
    is OverlayRenderModel.Status -> {
      val rebuildLayout =
        previousModel !is OverlayRenderModel.Status || previousTextSizeSp != nextTextSizeSp
      OverlayDiffAction.RenderStatus(
        message = nextModel.message,
        rebuildLayout = rebuildLayout,
      )
    }
    is OverlayRenderModel.Metrics -> {
      val canPatch =
        previousModel is OverlayRenderModel.Metrics &&
          previousTextSizeSp == nextTextSizeSp &&
          previousUseFahrenheit == nextUseFahrenheit &&
          previousModel.entries.size == nextModel.entries.size &&
          previousModel.entries.indices.all { idx ->
            previousModel.entries[idx].item == nextModel.entries[idx].item
          }
      if (!canPatch) {
        return OverlayDiffAction.RebuildMetrics(nextModel.entries)
      }
      val previousEntries = previousModel.entries
      val mutations =
        buildList {
          for (index in nextModel.entries.indices) {
            val prev = previousEntries[index]
            val next = nextModel.entries[index]
            val textChanged = prev.value != next.value
            val colorChanged = prev.colorArgb != next.colorArgb
            if (textChanged || colorChanged) {
              add(
                OverlaySlotMutation(
                  index = index,
                  textChanged = textChanged,
                  colorChanged = colorChanged,
                ),
              )
            }
          }
        }
      if (mutations.isEmpty()) {
        OverlayDiffAction.NoOp
      } else {
        OverlayDiffAction.PatchMetrics(mutations)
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

@ColorInt
private fun overlaySeverityColorArgb(
  celsius: Double,
  category: ThermalCategory,
): Int =
  when (ThermalClassifier.severityFor(celsius, category)) {
    ThermalSeverity.NORMAL -> OVERLAY_COLOR_WHITE
    ThermalSeverity.WARM -> OVERLAY_COLOR_WARM
    ThermalSeverity.HOT -> OVERLAY_COLOR_HOT
  }

@DrawableRes
private fun overlayIconRes(type: OverlayIconType): Int =
  when (type) {
    OverlayIconType.CPU -> R.drawable.ic_overlay_cpu
    OverlayIconType.GPU -> R.drawable.ic_overlay_gpu
    OverlayIconType.RAM -> R.drawable.ic_overlay_ram
    OverlayIconType.BATTERY -> R.drawable.ic_overlay_battery
    OverlayIconType.BOARD -> R.drawable.ic_overlay_board
    OverlayIconType.POWER -> R.drawable.ic_overlay_power
  }

private fun applyNoFrameRatePreference(view: View) {
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
    view.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE
  }
}

internal class OverlayPillView(context: Context) : LinearLayout(context) {
  private data class MetricSlot(
    val textView: TextView,
    var allocatedWidthPx: Int,
    var widthSample: String,
  )

  private val metricSlots = mutableListOf<MetricSlot>()
  private var statusView: TextView? = null
  private var lastRenderModel: OverlayRenderModel? = null
  private var lastTextSizeSp: Float? = null
  private var lastUseFahrenheit: Boolean? = null

  private val semiBoldTypeface: Typeface =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      Typeface.create(Typeface.DEFAULT, 600, false)
    } else {
      Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

  init {
    orientation = VERTICAL
    isClickable = true
    background =
      GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dpF(10f)
        setColor(OVERLAY_COLOR_BG)
      }
    applyNoFrameRatePreference(this)
  }

  override fun performClick(): Boolean = super.performClick()

  fun render(state: OverlayUiState) {
    val nextModel = buildOverlayRenderModel(state)
    val diff =
      computeOverlayDiff(
        previousModel = lastRenderModel,
        previousTextSizeSp = lastTextSizeSp,
        previousUseFahrenheit = lastUseFahrenheit,
        nextModel = nextModel,
        nextTextSizeSp = state.textSizeSp,
        nextUseFahrenheit = state.useFahrenheit,
      )

    when (diff) {
      OverlayDiffAction.NoOp -> return
      is OverlayDiffAction.RenderStatus -> renderStatus(diff.message, state.textSizeSp, diff.rebuildLayout)
      is OverlayDiffAction.RebuildMetrics -> rebuildMetrics(diff.entries, state.textSizeSp, state.useFahrenheit)
      is OverlayDiffAction.PatchMetrics ->
        patchMetrics((nextModel as OverlayRenderModel.Metrics).entries, diff.mutations, state.useFahrenheit)
    }

    lastRenderModel = nextModel
    lastTextSizeSp = state.textSizeSp
    lastUseFahrenheit = state.useFahrenheit
  }

  private fun renderStatus(
    message: String,
    textSizeSp: Float,
    rebuildLayout: Boolean,
  ) {
    val currentStatus = statusView
    if (rebuildLayout || currentStatus == null) {
      val hPadPx = dp((textSizeSp * 0.8f).coerceAtLeast(8f))
      val vPadPx = dp((textSizeSp * 0.45f).coerceAtLeast(4f))
      setPadding(hPadPx, vPadPx, hPadPx, vPadPx)
      removeAllViews()
      metricSlots.clear()

      val textView =
        TextView(context).apply {
          setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
          fontFeatureSettings = "tnum"
          includeFontPadding = false
          maxLines = 1
          setTextColor(OVERLAY_COLOR_WHITE)
          text = message
          applyNoFrameRatePreference(this)
        }
      addView(textView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
      statusView = textView
    } else if (currentStatus.text.toString() != message) {
      currentStatus.text = message
    }
  }

  private fun rebuildMetrics(
    entries: List<ResolvedOverlayEntry>,
    textSizeSp: Float,
    useFahrenheit: Boolean,
  ) {
    val iconSizePx = dp(textSizeSp + 1f)
    val itemGapPx = dp((textSizeSp * 0.55f).coerceAtLeast(5f))
    val rowGapPx = dp((textSizeSp * 0.25f).coerceAtLeast(2f))
    val hPadPx = dp((textSizeSp * 0.8f).coerceAtLeast(8f))
    val vPadPx = dp((textSizeSp * 0.45f).coerceAtLeast(4f))
    val iconTextGapPx = dp(3f)

    setPadding(hPadPx, vPadPx, hPadPx, vPadPx)
    removeAllViews()
    statusView = null
    metricSlots.clear()

    entries.chunked(3).forEachIndexed { rowIndex, rowEntries ->
      val rowLayout =
        LinearLayout(context).apply {
          orientation = HORIZONTAL
          gravity = Gravity.CENTER_VERTICAL
          applyNoFrameRatePreference(this)
        }

      rowEntries.forEachIndexed { entryIndex, entry ->
        val itemLayout =
          LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            applyNoFrameRatePreference(this)
          }

        val iconView =
          ImageView(context).apply {
            setImageResource(overlayIconRes(entry.icon))
            scaleType = ImageView.ScaleType.FIT_CENTER
            applyNoFrameRatePreference(this)
          }
        itemLayout.addView(iconView, LayoutParams(iconSizePx, iconSizePx))

        val valueView =
          TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            typeface = semiBoldTypeface
            fontFeatureSettings = "tnum"
            includeFontPadding = false
            maxLines = 1
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(entry.colorArgb)
            text = entry.value
            applyNoFrameRatePreference(this)
          }
        val widthSample = stableMetricWidthSample(entry.item, entry.value, useFahrenheit)
        val sampleWidthPx = ceil(valueView.paint.measureText(widthSample)).toInt()
        val valueWidthPx = ceil(valueView.paint.measureText(entry.value)).toInt()
        val allocatedWidthPx = maxOf(sampleWidthPx, valueWidthPx) + 2

        val valueParams =
          LayoutParams(allocatedWidthPx, LayoutParams.WRAP_CONTENT).apply {
            marginStart = iconTextGapPx
          }
        itemLayout.addView(valueView, valueParams)

        val itemParams =
          LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = if (entryIndex > 0) itemGapPx else 0
          }
        rowLayout.addView(itemLayout, itemParams)

        metricSlots +=
          MetricSlot(
            textView = valueView,
            allocatedWidthPx = allocatedWidthPx,
            widthSample = widthSample,
          )
      }

      val rowParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
          topMargin = if (rowIndex > 0) rowGapPx else 0
        }
      addView(rowLayout, rowParams)
    }
  }

  private fun patchMetrics(
    entries: List<ResolvedOverlayEntry>,
    mutations: List<OverlaySlotMutation>,
    useFahrenheit: Boolean,
  ) {
    mutations.forEach { mutation ->
      val slot = metricSlots.getOrNull(mutation.index) ?: return@forEach
      val entry = entries.getOrNull(mutation.index) ?: return@forEach
      if (mutation.textChanged) {
        val nextSample = stableMetricWidthSample(entry.item, entry.value, useFahrenheit)
        val neededValueWidthPx = ceil(slot.textView.paint.measureText(entry.value)).toInt() + 2
        if (nextSample != slot.widthSample) {
          val targetWidthPx =
            maxOf(
              ceil(slot.textView.paint.measureText(nextSample)).toInt() + 2,
              neededValueWidthPx,
            )
          slot.widthSample = nextSample
          if (targetWidthPx != slot.allocatedWidthPx) {
            slot.allocatedWidthPx = targetWidthPx
            slot.textView.layoutParams = slot.textView.layoutParams.apply { width = targetWidthPx }
          }
        } else if (neededValueWidthPx > slot.allocatedWidthPx) {
          slot.allocatedWidthPx = neededValueWidthPx
          slot.textView.layoutParams = slot.textView.layoutParams.apply { width = neededValueWidthPx }
        }
        slot.textView.text = entry.value
      }
      if (mutation.colorChanged) {
        slot.textView.setTextColor(entry.colorArgb)
      }
    }
  }

  private fun dp(value: Float): Int = dpF(value).roundToInt()

  private fun dpF(value: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)
}
