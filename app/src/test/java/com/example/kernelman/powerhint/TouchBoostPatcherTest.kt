package com.example.kernelman.powerhint

import com.example.kernelman.cpu.CpuClusters
import com.example.kernelman.cpu.CpuPolicy
import com.example.kernelman.profile.CpuProfile
import com.example.kernelman.profile.CpuProfilesStore
import com.example.kernelman.profile.buildProfileSnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchBoostPatcherTest {
  /** The nodes and touch/launch hints of a real Poco F6 (LineageOS) file. */
  private val stockRaw = checkNotNull(javaClass.getResource("/powerhint_peridot.json")).readText()

  private val policies =
    listOf(
      policy("policy0", listOf(0, 1, 2), 364_800, 441_600, 595_200, 787_200, 902_400, 1_017_600, 1_113_600, 1_228_800, 1_344_000, 1_843_200, 2_016_000),
      policy("policy3", listOf(3, 4, 5, 6), 480_000, 633_600, 787_200, 940_800, 1_056_000, 1_286_400, 2_707_200),
      policy("policy7", listOf(7), 480_000, 633_600, 960_000, 1_651_200, 2_918_400),
    )
  private val stock = TouchBoostPatcher.parse(stockRaw, policies)

  @Test
  fun `reads what the rom does on touch`() {
    assertEquals(mapOf("policy0" to 1_843_200L, "policy3" to 1_286_400L, "policy7" to 1_651_200L), stock.clusterFloorsKhz)
    assertEquals("2", stock.schedBoostValue)
    assertTrue(stock.schedBoostEnabled)
    assertEquals("Stock pins LITTLE 1.84 GHz · BIG 1.29 GHz · Prime 1.65 GHz on every touch", TouchBoostPatcher.summarize(stock, policies))
  }

  @Test
  fun `presets snap to clocks each cluster really has`() {
    fun floors(preset: TouchBoostPreset) = TouchBoostPatcher.configFor(preset, stock, policies).clusterMinFreqKhz.values.toList()
    assertEquals(listOf(1_113_600L, 940_800L, 0L), floors(TouchBoostPreset.BALANCED))
    assertEquals(listOf(902_400L, 0L, 0L), floors(TouchBoostPreset.LIGHT))
    assertEquals(listOf(0L, 0L, 0L), floors(TouchBoostPreset.OFF))
    assertEquals(listOf(1_843_200L, 1_286_400L, 1_651_200L), floors(TouchBoostPreset.STOCK))
    assertFalse(TouchBoostPatcher.configFor(TouchBoostPreset.BALANCED, stock, policies).schedBoostEnabled)
  }

  @Test
  fun `a preset never raises a floor above stock`() {
    val gentle = stock.copy(clusterFloorsKhz = mapOf("policy0" to 787_200L, "policy3" to 0L, "policy7" to 0L))
    assertEquals(
      mapOf("policy0" to 787_200L, "policy3" to 0L, "policy7" to 0L),
      TouchBoostPatcher.configFor(TouchBoostPreset.BALANCED, gentle, policies).clusterMinFreqKhz,
    )
  }

  @Test
  fun `balanced adds its floor to the node and requests it`() {
    val patched = patch(TouchBoostPreset.BALANCED)
    val value = "0:1113600 1:1113600 2:1113600 3:940800 4:940800 5:940800 6:940800 7:0"

    assertEquals(value, interaction(patched)[CPU_NODE])
    val stockValues = values(stockRaw, CPU_NODE)
    assertEquals("new values go last, where any other active hint outranks them", stockValues + value, values(patched, CPU_NODE))
    assertEquals("the idle value is unchanged", "0", node(patched, CPU_NODE).getValue("DefaultIndex").jsonPrimitive.content)
  }

  @Test
  fun `only the touch hint changes`() {
    TouchBoostPreset.entries.forEach { preset ->
      val patched = patch(preset)
      fun others(raw: String) = actions(raw).filter { it.getValue("PowerHint").jsonPrimitive.content != "INTERACTION" }
      assertEquals("$preset", others(stockRaw), others(patched))
      assertEquals("$preset leaves unrelated nodes alone", nodes(stockRaw).filter { name(it) != CPU_NODE }, nodes(patched).filter { name(it) != CPU_NODE })
    }
  }

  @Test
  fun `every requested value is listed exactly once whatever is chosen`() {
    val custom = TouchBoostConfig(TouchBoostPreset.CUSTOM, mapOf("policy0" to 1_344_000L, "policy3" to 1_286_400L, "policy7" to 1_651_200L), schedBoostEnabled = true)
    (TouchBoostPreset.entries.map { patch(it) } + TouchBoostPatcher.patch(stockRaw, custom, policies)).forEach { patched ->
      actions(patched).forEach { action ->
        val listed = values(patched, action.getValue("Node").jsonPrimitive.content)
        assertEquals(1, listed.count { it == action.getValue("Value").jsonPrimitive.content })
      }
    }
    assertEquals("a value the rom already lists is reused", 4, values(TouchBoostPatcher.patch(stockRaw, custom, policies), CPU_NODE).size)
  }

  @Test
  fun `off drops its requests instead of outranking an app launch`() {
    val off = interaction(patch(TouchBoostPreset.OFF))
    // Index 0 wins over every other active hint, so asking for "0" would also cancel LAUNCH's boost.
    assertFalse(CPU_NODE in off)
    assertFalse(SCHED_NODE in off)
    assertEquals("this rom's memory floor has no zero to fall back to", "681000", off[DDR_NODE])
    assertEquals(interaction(stockRaw).size - 2, off.size)

    val zeroable = stockRaw.replace("\"547000\"", "\"0\"")
    assertFalse(DDR_NODE in interaction(TouchBoostPatcher.patch(zeroable, TouchBoostConfig(TouchBoostPreset.OFF), policies)))
    assertTrue(DDR_NODE in interaction(TouchBoostPatcher.patch(zeroable, TouchBoostConfig(TouchBoostPreset.LIGHT), policies)))
  }

  @Test
  fun `custom keeps the scheduler boost when asked to`() {
    val custom = TouchBoostConfig(TouchBoostPreset.CUSTOM, mapOf("policy0" to 595_200L), schedBoostEnabled = true)
    val requested = interaction(TouchBoostPatcher.patch(stockRaw, custom, policies))
    assertEquals("2", requested[SCHED_NODE])
    assertEquals("0:595200 1:595200 2:595200 3:0 4:0 5:0 6:0 7:0", requested[CPU_NODE])
    assertFalse(SCHED_NODE in interaction(TouchBoostPatcher.patch(stockRaw, custom.copy(schedBoostEnabled = false), policies)))
  }

  @Test
  fun `custom floors saved elsewhere are snapped to this phone`() {
    val foreign = TouchBoostConfig(TouchBoostPreset.CUSTOM, mapOf("policy0" to 1_000_000L, "policy9" to 2_000_000L))
    assertEquals(mapOf("policy0" to 902_400L, "policy3" to 0L, "policy7" to 0L), TouchBoostPatcher.normalize(foreign, stock, policies).clusterMinFreqKhz)
  }

  @Test
  fun `stock returns the original file`() {
    assertEquals(stockRaw, patch(TouchBoostPreset.STOCK))
  }

  @Test
  fun `recognises its own overrides`() {
    listOf(TouchBoostPreset.BALANCED, TouchBoostPreset.LIGHT, TouchBoostPreset.OFF).forEach { preset ->
      val active = TouchBoostPatcher.parse(patch(preset), policies, isStock = false)
      assertEquals(TouchBoostPatcher.configFor(preset, stock, policies), TouchBoostPatcher.describe(active, stock, policies))
    }
    val custom = TouchBoostConfig(TouchBoostPreset.CUSTOM, mapOf("policy0" to 595_200L, "policy3" to 0L, "policy7" to 960_000L), schedBoostEnabled = true)
    val active = TouchBoostPatcher.parse(TouchBoostPatcher.patch(stockRaw, custom, policies), policies, isStock = false)
    assertEquals(custom, TouchBoostPatcher.describe(active, stock, policies))
  }

  @Test
  fun `a node without a default index keeps idling at its last value`() {
    val raw = minimal(values = listOf("0:1500000 4:1500000", "0:0 4:0"), requested = "0:1500000 4:1500000")
    val patched = TouchBoostPatcher.patch(raw, TouchBoostConfig(TouchBoostPreset.LIGHT), twoClusters)
    assertEquals(listOf("0:1500000 4:1500000", "0:0 4:0", "0:900000 4:0"), values(patched, "Min"))
    assertEquals("1", node(patched, "Min").getValue("DefaultIndex").jsonPrimitive.content)
  }

  @Test
  fun `a hint is never left without actions`() {
    val raw = minimal(values = listOf("0:1500000 4:1500000", "0:0 4:0"), requested = "0:1500000 4:1500000")
    assertEquals(mapOf("Min" to "0:0 4:0"), interaction(TouchBoostPatcher.patch(raw, TouchBoostConfig(TouchBoostPreset.OFF), twoClusters)))
  }

  @Test
  fun `a rom that only boosts the scheduler can be calmed and given floors`() {
    val raw =
      """{"Nodes":[{"Name":"Min","Path":"/sys/kernel/msm_performance/parameters/cpu_min_freq","Values":["0:0 4:0"]},""" +
        """{"Name":"Sched","Path":"/proc/sys/walt/sched_boost","Values":["1","0"]}],""" +
        """"Actions":[{"PowerHint":"INTERACTION","Node":"Sched","Value":"1","Duration":0}]}"""
    fun requested(config: TouchBoostConfig) = interaction(TouchBoostPatcher.patch(raw, config, twoClusters))
    assertEquals(mapOf("Min" to "0:0 1:0 2:0 3:0 4:0"), requested(TouchBoostConfig(TouchBoostPreset.OFF)))
    val custom = TouchBoostConfig(TouchBoostPreset.CUSTOM, mapOf("policy4" to 500_000L), schedBoostEnabled = true)
    assertEquals(mapOf("Sched" to "1", "Min" to "0:0 1:0 2:0 3:0 4:500000"), requested(custom))
  }

  @Test
  fun `cluster cpus are inferred when the kernel does not list them`() {
    val unlisted = policies.map { it.copy(relatedCpus = emptyList()) }
    assertEquals(stock.clusterFloorsKhz, TouchBoostPatcher.parse(stockRaw, unlisted).clusterFloorsKhz)
    assertEquals(
      interaction(patch(TouchBoostPreset.BALANCED)),
      interaction(TouchBoostPatcher.patch(stockRaw, TouchBoostConfig(TouchBoostPreset.BALANCED), unlisted)),
    )
  }

  @Test
  fun `unsupported files are refused`() {
    fun reason(raw: String) = assertThrows(TouchBoostException::class.java) { TouchBoostPatcher.parse(raw, policies) }.error
    listOf(
      "",
      "not json",
      "[]",
      "{}",
      """{"Nodes":[],"Actions":[]}""",
      """{"Nodes":[],"Actions":[{"PowerHint":"INTERACTION","Node":"X","Value":"1"}]}""",
      minimal(values = listOf("0:0 4:0"), requested = "0:0 4:0"),
      minimal(values = listOf("1500000"), requested = "1500000"),
    ).forEach { assertTrue(it, reason(it) is TouchBoostError.Unsupported) }
  }

  @Test
  fun `files libperfmgr would reject never pass validation`() {
    TouchBoostPatcher.validate(stockRaw)
    listOf(
      minimal(values = listOf("0:0"), requested = "0:1"),
      minimal(values = listOf("0:0", "0:0"), requested = "0:0"),
      minimal(values = listOf("0:0"), requested = "0:0").replace("\"Node\":\"Min\"", "\"Node\":\"Gone\""),
    ).forEach { raw ->
      assertTrue(assertThrows(TouchBoostException::class.java) { TouchBoostPatcher.validate(raw) }.error is TouchBoostError.InvalidConfig)
    }
  }

  @Test
  fun `clusters get readable names`() {
    assertEquals(mapOf("policy0" to "CPU"), CpuClusters.labels(listOf("policy0")))
    assertEquals(mapOf("policy0" to "LITTLE", "policy4" to "BIG"), CpuClusters.labels(listOf("policy4", "policy0")))
    assertEquals(listOf("LITTLE", "BIG", "Prime"), CpuClusters.labels(policies.map(CpuPolicy::name)).values.toList())
    assertEquals(listOf("LITTLE", "BIG 1", "BIG 2", "Prime"), CpuClusters.labels(listOf("policy0", "policy2", "policy5", "policy7")).values.toList())
  }

  @Test
  fun `profiles saved before touch boost still load`() {
    val json = Json { ignoreUnknownKeys = true }
    val legacy = """{"profiles":[{"id":"a","name":"Old","createdAtEpochMs":1,"updatedAtEpochMs":2,"policies":[],"gpuPolicies":[]}]}"""
    assertNull(json.decodeFromString<CpuProfilesStore>(legacy).profiles.single().touchBoost)

    val profile = CpuProfile("b", "New", 1L, 2L, touchBoost = TouchBoostPatcher.configFor(TouchBoostPreset.LIGHT, stock, policies))
    assertEquals(profile, json.decodeFromString<CpuProfile>(json.encodeToString(CpuProfile.serializer(), profile)))
  }

  @Test
  fun `snapshots carry the touch boost`() {
    val config = TouchBoostConfig(TouchBoostPreset.OFF)
    assertEquals(config, buildProfileSnapshot(policies, emptyMap(), emptyList(), emptyMap(), config).touchBoost)
    assertNull(buildProfileSnapshot(policies, emptyMap(), emptyList(), emptyMap()).touchBoost)
  }

  private val twoClusters = listOf(policy("policy0", listOf(0, 1, 2, 3), 300_000, 900_000, 1_500_000), policy("policy4", listOf(4), 500_000, 1_500_000))

  private fun minimal(values: List<String>, requested: String) =
    """{"Nodes":[{"Name":"Min","Path":"/sys/kernel/msm_performance/parameters/cpu_min_freq","Values":[${values.joinToString { "\"$it\"" }}]}],""" +
      """"Actions":[{"PowerHint":"INTERACTION","Node":"Min","Value":"$requested","Duration":0}]}"""

  private fun patch(preset: TouchBoostPreset) = TouchBoostPatcher.patch(stockRaw, TouchBoostConfig(preset), policies)

  private fun nodes(raw: String) = Json.parseToJsonElement(raw).jsonObject.getValue("Nodes").jsonArray.map { it.jsonObject }

  private fun actions(raw: String) = Json.parseToJsonElement(raw).jsonObject.getValue("Actions").jsonArray.map { it.jsonObject }

  private fun name(node: JsonObject) = node.getValue("Name").jsonPrimitive.content

  private fun node(raw: String, name: String) = nodes(raw).single { name(it) == name }

  private fun values(raw: String, name: String) = node(raw, name).getValue("Values").jsonArray.map { it.jsonPrimitive.content }

  /** What a touch requests, by node. */
  private fun interaction(raw: String) =
    actions(raw)
      .filter { it.getValue("PowerHint").jsonPrimitive.content == "INTERACTION" }
      .associate { it.getValue("Node").jsonPrimitive.content to it.getValue("Value").jsonPrimitive.content }

  private fun policy(name: String, cpus: List<Int>, vararg freqs: Long) =
    CpuPolicy(
      name = name,
      cpuInfoMinFreqKhz = freqs.first(),
      cpuInfoMaxFreqKhz = freqs.last(),
      scalingMinFreqKhz = freqs.first(),
      scalingMaxFreqKhz = freqs.last(),
      scalingCurFreqKhz = null,
      governor = "walt",
      availableFreqsKhz = freqs.toList(),
      availableGovernors = listOf("walt"),
      relatedCpus = cpus,
    )

  private companion object {
    const val CPU_NODE = "sysKernelMsmPerformanceParametersCpuMinFreq"
    const val SCHED_NODE = "procSysWaltSchedBoost"
    const val DDR_NODE = "sysDevicesSystemCpuBusDcvsDdr24091000QcomBwmonDdrMinFreq"
  }
}
