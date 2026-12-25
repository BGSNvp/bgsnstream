package com.bgsn.stream

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GcSyncTest {
    private fun feed(homeAway: String) = JSONObject("""
        {"situation":{"inning":2,"half":"bottom","balls":1,"strikes":2,"outs":1,
          "baserunners":{"first":{"occupied":true},"second":{"occupied":false},"third":{"occupied":true}},
          "scores":{"team":4,"opponent":3}},
         "meta":{"home_away":"$homeAway","is_stale":false}}
    """)

    @Test fun mapsCountRunnersAndHomeScore() {
        val f = GcSync.toBgsn(feed("home"))!!
        assertEquals(2, f["inning"]); assertEquals("bot", f["half"])
        assertEquals(1, f["balls"]); assertEquals(2, f["strikes"]); assertEquals(1, f["outs"])
        assertEquals(true, f["on1"]); assertEquals(false, f["on2"]); assertEquals(true, f["on3"])
        assertEquals(4, f["homeScore"]); assertEquals(3, f["awayScore"])
    }

    @Test fun awayTeamScoreGoesToAway() {
        val f = GcSync.toBgsn(feed("away"))!!
        assertEquals(3, f["homeScore"]); assertEquals(4, f["awayScore"])
    }

    @Test fun noSituation() = assertNull(GcSync.toBgsn(JSONObject("{}")))

    @Test fun gameLink() {
        assertEquals("bb993877-b7ab-4cfa-9def-a4fe4d03f89e",
            GcSync.eventId("https://web.gc.com/teams/hp37BG0UfOwi/schedule/bb993877-b7ab-4cfa-9def-a4fe4d03f89e/box-score"))
        assertNull(GcSync.eventId("https://web.gc.com/teams/hp37BG0UfOwi"))
    }
}
