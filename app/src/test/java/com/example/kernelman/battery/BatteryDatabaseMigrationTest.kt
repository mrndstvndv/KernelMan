package com.example.kernelman.battery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryDatabaseMigrationTest {
  private val addColumn = Regex("ALTER TABLE (\\w+) ADD COLUMN (\\w+) (INTEGER|REAL|TEXT)")

  @Test
  fun `upgrading only ever adds nullable columns`() {
    BatteryDatabase.upgradeToVersion2.forEach { assertTrue(it, addColumn.matches(it)) }
    assertEquals(BatteryDatabase.upgradeToVersion2.size, BatteryDatabase.upgradeToVersion2.toSet().size)
  }

  @Test
  fun `new installs get the same columns as upgraded ones`() {
    BatteryDatabase.upgradeToVersion2.forEach { statement ->
      val (table, column, type) = addColumn.matchEntire(statement)!!.destructured
      val create = BatteryDatabase.schema.single { it.startsWith("CREATE TABLE $table ") }
      assertTrue("$table.$column", Regex("\\b$column $type\\b").containsMatchIn(create))
    }
  }
}
