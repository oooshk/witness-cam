package com.oooshk.witnesscam

import com.oooshk.witnesscam.Health.Warning
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HealthTest {
    private val ok = Health.State(80, charging = false, freeStorageBytes = 9_000_000_000, cloudFreeBytes = 1_500_000_000, cloudFull = false)

    @Test fun warnsOnlyAboutRealProblems() {
        assertEquals(emptyList<Warning>(), Health.warnings(ok))
        assertEquals(emptyList<Warning>(), Health.warnings(ok.copy(cloudFreeBytes = null, batteryPercent = -1)))
        assertEquals(emptyList<Warning>(), Health.warnings(ok.copy(batteryPercent = 10, charging = true)))
        assertEquals(
            listOf(Warning.CLOUD_LOW, Warning.STORAGE_LOW, Warning.BATTERY_LOW),
            Health.warnings(Health.State(15, false, 900_000_000, 100_000_000, false)),
        )
        assertEquals(listOf(Warning.CLOUD_FULL), Health.warnings(ok.copy(cloudFull = true, cloudFreeBytes = 0)))
    }

    @Test fun readsDropboxSpaceForPersonalAndTeamAccounts() {
        val personal = JSONObject("""{"used": 500, "allocation": {".tag": "individual", "allocated": 2000}}""")
        assertEquals(1500, DropboxUploader.parseSpace(personal).freeBytes)
        val team = """{"used": 100, "allocation": {".tag": "team", "used": 9000, "allocated": 10000, "user_within_team_space_allocated": %d}}"""
        assertEquals(1000, DropboxUploader.parseSpace(JSONObject(team.format(0))).freeBytes)
        assertEquals(200, DropboxUploader.parseSpace(JSONObject(team.format(300))).freeBytes)
    }
}
