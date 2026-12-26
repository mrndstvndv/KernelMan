package com.example.kernelman.powerhint

import com.example.kernelman.battery.BatteryFormat
import com.example.kernelman.cpu.CpuClusters
import com.example.kernelman.cpu.CpuPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Reads and rewrites the `INTERACTION` hint of a libperfmgr `powerhint.json`. Pure, so it can be tested off-device.
 *
 * Three libperfmgr rules shape every edit, and breaking one either crashes PowerHAL or changes unrelated boosts:
 * - an action's `Value` has to be listed in its node's `Values`, and no value may be listed twice;
 * - when several hints are active the value with the lowest index wins, so new values go last, and "no floor" is
 *   expressed by dropping the action. Requesting the idle value (index 0) would beat an ongoing app launch;
 * - a node without a `DefaultIndex` idles at its last value, so that index is pinned before anything is appended.
 */
object TouchBoostPatcher {
  const val INTERACTION = "INTERACTION"
  private const val CPU_MIN_FREQ_PATH = "msm_performance/parameters/cpu_min_freq"
  private const val SCHED_BOOST_PATH = "walt/sched_boost"
  private const val DDR_MIN_FREQ_PATH = "bwmon-ddr/min_freq"

  private const val BALANCED_LITTLE_KHZ = 1_150_000L
  private const val BALANCED_BIG_KHZ = 960_000L
  private const val LIGHT_LITTLE_KHZ = 905_000L

  private val whitespace = Regex("\\s+")
  private val cpuFloor = Regex("(\\d+):(\\d+)")

  // region Reading

  /**
   * Describes what [raw] does on a touch, or throws [TouchBoostException] when KernelMan can't control it.
   * A file KernelMan patched itself may legitimately have no floors left, so only [isStock] files must have some.
   */
  fun parse(raw: String, policies: List<CpuPolicy>, isStock: Boolean = true): ParsedPowerHintInfo {
    val root = decode(raw)
    val nodes = root.objects("Nodes")
    val interaction = root.objects("Actions").filter { it.text("PowerHint") == INTERACTION }
    if (interaction.isEmpty()) unsupported("This ROM does not define a touch boost.")

    fun node(suffix: String) = nodes.firstOrNull { it.text("Path")?.endsWith(suffix) == true }?.text("Name")
    fun requested(node: String?) = node?.let { name -> interaction.firstOrNull { it.text("Node") == name }?.text("Value") }

    val cpuNode = node(CPU_MIN_FREQ_PATH) ?: unsupported("This ROM's touch boost does not use a CPU floor KernelMan can control.")
    val schedNode = node(SCHED_BOOST_PATH)
    val cpuFloors = requested(cpuNode)?.let { parseCpuFloors(it) ?: unsupported("This ROM's CPU touch floors use an unknown format.") }.orEmpty()
    val schedValue = requested(schedNode)
    if (isStock && cpuFloors.values.none { it > 0L } && schedValue == null) unsupported("This ROM does not raise the CPU on touch.")

    return ParsedPowerHintInfo(
      cpuMinFreqNode = cpuNode,
      schedBoostNode = schedNode,
      ddrMinFreqNode = node(DDR_MIN_FREQ_PATH),
      interactionCpuFloorsKhz = cpuFloors,
      clusterFloorsKhz = cpusByPolicy(policies, cpuFloors.keys).mapValues { (_, cpus) -> cpus.maxOfOrNull { cpuFloors[it] ?: 0L } ?: 0L },
      schedBoostValue = schedValue,
    )
  }

  /** Names the preset [active] corresponds to, so an override applied earlier is recognised again. */
  fun describe(active: ParsedPowerHintInfo, stock: ParsedPowerHintInfo, policies: List<CpuPolicy>): TouchBoostConfig {
    val current = TouchBoostConfig(TouchBoostPreset.CUSTOM, active.clusterFloorsKhz, active.schedBoostEnabled)
    return TouchBoostPreset.entries
      .filter { it != TouchBoostPreset.CUSTOM }
      .map { configFor(it, stock, policies) }
      .firstOrNull { it.clusterMinFreqKhz == current.clusterMinFreqKhz && it.schedBoostEnabled == current.schedBoostEnabled }
      ?: current
  }

  // endregion

  // region Presets

  /**
   * Resolves a preset to clocks this phone really has. A preset never raises a floor above the ROM's own, because
   * its whole point is to calm the boost down. [TouchBoostPreset.CUSTOM] starts from the stock floors.
   */
  fun configFor(preset: TouchBoostPreset, stock: ParsedPowerHintInfo, policies: List<CpuPolicy>): TouchBoostConfig {
    val labels = CpuClusters.labels(policies.map(CpuPolicy::name))
    fun floors(limitKhz: (String) -> Long) =
      policies.associate { policy ->
        val limit = minOf(limitKhz(labels.getValue(policy.name)), stock.clusterFloorsKhz[policy.name] ?: 0L)
        policy.name to snapDown(limit, policy.availableFreqsKhz)
      }

    return when (preset) {
      TouchBoostPreset.STOCK,
      TouchBoostPreset.CUSTOM,
      -> TouchBoostConfig(preset, stock.clusterFloorsKhz, stock.schedBoostEnabled)
      TouchBoostPreset.BALANCED ->
        TouchBoostConfig(
          preset,
          floors { label ->
            when {
              label == CpuClusters.PRIME -> 0L
              label.startsWith(CpuClusters.BIG) -> BALANCED_BIG_KHZ
              else -> BALANCED_LITTLE_KHZ
            }
          },
        )
      TouchBoostPreset.LIGHT ->
        TouchBoostConfig(preset, floors { label -> if (label == CpuClusters.PRIME || label.startsWith(CpuClusters.BIG)) 0L else LIGHT_LITTLE_KHZ })
      TouchBoostPreset.OFF -> TouchBoostConfig(preset, floors { 0L })
    }
  }

  /** Re-resolves a saved config for the current phone and drops clusters it doesn't have. */
  fun normalize(config: TouchBoostConfig, stock: ParsedPowerHintInfo, policies: List<CpuPolicy>): TouchBoostConfig =
    if (config.preset == TouchBoostPreset.CUSTOM) {
      config.copy(clusterMinFreqKhz = policies.associate { it.name to snapDown(config.clusterMinFreqKhz[it.name] ?: 0L, it.availableFreqsKhz) })
    } else {
      configFor(config.preset, stock, policies)
    }

  /** The fastest available clock that is not above [limitKhz], or 0 (no floor) when there is none. */
  private fun snapDown(limitKhz: Long, available: List<Long>): Long =
    if (available.isEmpty()) limitKhz else available.filter { it <= limitKhz }.maxOrNull() ?: 0L

  // endregion

  // region Patching

  /** Returns [stockRaw] with its touch boost changed to [config]. Every other hint stays exactly as it was. */
  fun patch(stockRaw: String, config: TouchBoostConfig, policies: List<CpuPolicy>): String {
    val stock = parse(stockRaw, policies)
    if (config.preset == TouchBoostPreset.STOCK) return stockRaw
    val target = normalize(config, stock, policies)

    val cpuValue = cpuFloorValue(target, stock, policies)
    // Null drops the request; a node missing from this map keeps the ROM's request.
    val requests = LinkedHashMap<String, String?>()
    requests[stock.cpuMinFreqNode] = cpuValue.takeIf { target.clusterMinFreqKhz.values.any { it > 0L } }
    if (stock.schedBoostNode != null && !target.schedBoostEnabled) requests[stock.schedBoostNode] = null

    val root = decode(stockRaw)
    val ddrNode = root.objects("Nodes").firstOrNull { it.text("Name") == stock.ddrMinFreqNode }
    if (target.preset == TouchBoostPreset.OFF && ddrNode != null && "0" in ddrNode.values()) requests[ddrNode.text("Name").orEmpty()] = null

    var actions = rewriteActions(root.array("Actions"), requests)
    if (actions.none { it.isInteraction() }) {
      // PowerHAL treats a hint without actions as unsupported, so an otherwise empty one keeps a harmless request.
      requests[stock.cpuMinFreqNode] = cpuValue
      actions = rewriteActions(root.array("Actions"), requests)
    }
    val nodes = root.array("Nodes").map { node -> requests[(node as? JsonObject)?.text("Name")]?.let { addValue(node as JsonObject, it) } ?: node }
    val patched = JsonObject(root + mapOf("Nodes" to JsonArray(nodes), "Actions" to JsonArray(actions))).toString()
    validate(patched)
    return patched
  }

  /** Re-checks what libperfmgr checks on start, so a file it would refuse is never mounted. */
  fun validate(raw: String) {
    val root = decode(raw)
    val valuesByNode = root.objects("Nodes").associate { it.text("Name") to it.values() }
    val duplicated = valuesByNode.entries.firstOrNull { (_, values) -> values.size != values.toSet().size }
    if (duplicated != null) invalid("${duplicated.key} lists a value twice")
    root.objects("Actions").filter { it.text("Node") != null }.forEach { action ->
      val values = valuesByNode[action.text("Node")] ?: invalid("${action.text("PowerHint")} uses an unknown node")
      if (action.text("Value") !in values) invalid("${action.text("PowerHint")} uses a value ${action.text("Node")} does not list")
    }
  }

  fun isSameContent(a: String, b: String): Boolean = runCatching { decode(a) == decode(b) }.getOrDefault(false)

  private fun rewriteActions(actions: JsonArray, requests: Map<String, String?>): List<JsonElement> {
    val rewritten =
      actions.mapNotNull { action ->
        val node = (action as? JsonObject)?.text("Node")
        if (!action.isInteraction() || node !in requests) return@mapNotNull action
        requests[node]?.let { value -> JsonObject((action as JsonObject) + ("Value" to JsonPrimitive(value))) }
      }
    // A floor chosen for a ROM whose touch boost had none needs a request of its own.
    val missing =
      requests.filter { (node, value) -> value != null && rewritten.none { it.isInteraction() && (it as JsonObject).text("Node") == node } }
    return rewritten +
      missing.map { (node, value) ->
        JsonObject(
          mapOf("PowerHint" to JsonPrimitive(INTERACTION), "Node" to JsonPrimitive(node), "Value" to JsonPrimitive(value), "Duration" to JsonPrimitive(0)),
        )
      }
  }

  private fun addValue(node: JsonObject, value: String): JsonObject {
    val values = node.array("Values")
    if (value in node.values()) return node
    val defaultIndex = node["DefaultIndex"] ?: JsonPrimitive(values.lastIndex.coerceAtLeast(0))
    return JsonObject(node + mapOf("Values" to JsonArray(values + JsonPrimitive(value)), "DefaultIndex" to defaultIndex))
  }

  /**
   * Formats floors the way the ROM does (`0:1113600 1:1113600 …`), for the same CPUs in the same order. Many ROMs name
   * just one CPU per cluster, so others are only added for a cluster the ROM left out and the user gave a floor.
   */
  private fun cpuFloorValue(target: TouchBoostConfig, stock: ParsedPowerHintInfo, policies: List<CpuPolicy>): String {
    val listed = stock.interactionCpuFloorsKhz.keys
    val cpus = cpusByPolicy(policies, listed)
    val policyByCpu = cpus.flatMap { (policy, members) -> members.map { it to policy } }.toMap()
    val added =
      cpus
        .filter { (policy, members) -> members.none { it in listed } && (listed.isEmpty() || (target.clusterMinFreqKhz[policy] ?: 0L) > 0L) }
        .values
        .flatten()
        .sorted()
    return (listed + added).joinToString(" ") { cpu ->
      // A CPU outside every known policy keeps what the ROM asked for.
      val floor = policyByCpu[cpu]?.let { target.clusterMinFreqKhz[it] ?: 0L } ?: stock.interactionCpuFloorsKhz[cpu] ?: 0L
      "$cpu:$floor"
    }
  }

  // endregion

  fun summarize(stock: ParsedPowerHintInfo, policies: List<CpuPolicy>): String {
    val labels = CpuClusters.labels(policies.map(CpuPolicy::name))
    val floors =
      CpuClusters
        .sort(labels.keys)
        .mapNotNull { name -> stock.clusterFloorsKhz[name]?.takeIf { it > 0L }?.let { "${labels[name]} ${BatteryFormat.frequency(it)}" } }
    return if (floors.isEmpty()) "Stock boosts the scheduler on every touch" else "Stock pins ${floors.joinToString(" · ")} on every touch"
  }

  /** Uses the kernel's CPU lists, or assumes each policy runs up to the next one's first CPU. */
  private fun cpusByPolicy(policies: List<CpuPolicy>, knownCpus: Set<Int>): Map<String, List<Int>> {
    val firstCpus = policies.mapNotNull { it.name.removePrefix("policy").toIntOrNull() }.sorted()
    return policies.associate { policy ->
      val first = policy.name.removePrefix("policy").toIntOrNull()
      val next = firstCpus.firstOrNull { first != null && it > first } ?: Int.MAX_VALUE
      policy.name to policy.relatedCpus.ifEmpty { knownCpus.filter { first != null && it >= first && it < next }.sorted() }
    }
  }

  private fun parseCpuFloors(value: String): Map<Int, Long>? {
    val floors = LinkedHashMap<Int, Long>()
    value.trim().split(whitespace).forEach { token ->
      val (cpu, khz) = cpuFloor.matchEntire(token)?.destructured ?: return null
      floors[cpu.toIntOrNull() ?: return null] = khz.toLongOrNull() ?: return null
    }
    return floors
  }

  private fun decode(raw: String): JsonObject {
    val root =
      try {
        Json.parseToJsonElement(raw) as? JsonObject
      } catch (exception: IllegalArgumentException) {
        throw TouchBoostException(TouchBoostError.Unsupported("The ROM's touch boost file could not be read."), exception)
      }
    if (root == null || root["Nodes"] !is JsonArray || root["Actions"] !is JsonArray) unsupported("The ROM's touch boost file has an unknown format.")
    return root
  }

  private fun JsonObject.array(key: String): JsonArray = this[key] as? JsonArray ?: JsonArray(emptyList())

  private fun JsonObject.objects(key: String): List<JsonObject> = array(key).filterIsInstance<JsonObject>()

  private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

  private fun JsonObject.values(): List<String> = array("Values").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

  private fun JsonElement.isInteraction(): Boolean = (this as? JsonObject)?.text("PowerHint") == INTERACTION

  private fun unsupported(reason: String): Nothing = throw TouchBoostException(TouchBoostError.Unsupported(reason))

  private fun invalid(reason: String): Nothing = throw TouchBoostException(TouchBoostError.InvalidConfig(reason))
}
