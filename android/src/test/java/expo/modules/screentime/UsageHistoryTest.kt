package expo.modules.screentime

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/**
 * The two weeks a comparison needs: which days are whole, what is kept, and
 * the comparison rule (shared with the Swift `ReportAppChanges`, section
 * "ReportAppChanges" of `scripts/swift-tests`: same cases, same numbers).
 */
class UsageHistoryTest {
  private val now = at(2026, 12, 24, 15, 0, zone = PARIS)
  private val finished = UsageHistory.finishedDays(now, PARIS)
  private val filter = ReportAppFilter(launchers = setOf("com.home"))
  private val minute = 60_000L

  private fun t(day: Int, h: Int, m: Int = 0) = at(2026, 12, day, h, m, zone = PARIS)
  private fun resumed(pkg: String, at: Long) = UsageEvent(at, pkg, UsageEventKind.ACTIVITY_RESUMED, "Main")
  private fun paused(pkg: String, at: Long) = UsageEvent(at, pkg, UsageEventKind.ACTIVITY_PAUSED, "Main")
  private fun read(days: List<UsageHistoryDay>, vararg events: UsageEvent) = UsageHistory.Reader(days, filter).also { reader -> events.forEach(reader::add) }.result()
  private fun day(date: String) = finished.first { it.date == date }

  /** A history where every one of the 14 days is stored: [recent] on each of the last seven, [earlier] on each of the seven before. */
  private fun full(recent: Map<String, Long>, earlier: Map<String, Long>) =
    UsageHistory(finished.mapIndexed { index, day -> day.date to if (index < 7) recent else earlier }.toMap())

  // The days

  @Test
  fun `the finished days are the 14 before today, the latest first, on the calendar`() {
    assertEquals(14, finished.size)
    assertEquals("2026-12-23", finished.first().date)
    assertEquals("2026-12-10", finished.last().date)
    assertEquals(ReportWindow.of("daily", t(23, 12), PARIS, java.util.Locale.US), finished.first().window)
    finished.zipWithNext { later, earlier -> assertEquals("one day after the other", earlier.window.endMs, later.window.startMs) }
    assertEquals("just after midnight, the day that ended", "2026-12-24", UsageHistory.finishedDays(at(2026, 12, 25, 0, 0, 1, PARIS), PARIS).first().date)
    // Paris went back an hour on 2026-10-25: that day has 25 hours, and none is skipped.
    val autumn = UsageHistory.finishedDays(at(2026, 10, 27, 0, 30, zone = PARIS), PARIS, 3)
    assertEquals(listOf("2026-10-26", "2026-10-25", "2026-10-24"), autumn.map { it.date })
    assertEquals(25 * 3_600_000L, autumn[1].window.durationMs)
  }

  // What Android still has

  @Test
  fun `one pass gives each day its own use, a session over midnight split between them`() {
    val reading = read(
      listOf(day("2026-12-23"), day("2026-12-22")),
      resumed("com.home", t(20, 9)),
      resumed("com.a", t(22, 23, 30)), paused("com.a", t(23, 0, 20)),
      resumed("com.b", t(23, 10)), paused("com.b", t(23, 10, 5)),
      resumed("com.a", t(24, 8)), paused("com.a", t(24, 9)),
    )
    assertEquals(mapOf("2026-12-22" to mapOf("com.a" to 30 * minute), "2026-12-23" to mapOf("com.a" to 20 * minute, "com.b" to 5 * minute)), reading.days)
    assertTrue(reading.gone.isEmpty())
  }

  @Test
  fun `a day whose beginning is gone is never stored, and one nobody used is a real zero`() {
    // Android's oldest event is from noon on the 21st: that day is cut, the 22nd is whole and empty.
    val reading = read(
      listOf(day("2026-12-22"), day("2026-12-21"), day("2026-12-20")),
      resumed("com.a", t(21, 12)), paused("com.a", t(21, 13)), resumed("com.a", t(23, 9)),
    )
    assertEquals(mapOf("2026-12-22" to emptyMap<String, Long>()), reading.days)
    assertEquals(setOf("2026-12-21", "2026-12-20"), reading.gone)
    assertEquals("an empty stream says nothing about any day", UsageHistory.Companion.Reading(emptyMap(), emptySet()), read(listOf(day("2026-12-22"))))
  }

  @Test
  fun `a day already stored or gone is not read again, and what is old goes with the names it needed`() {
    val history = UsageHistory(
      days = mapOf("2026-12-23" to mapOf("com.a" to 5 * minute), "2026-12-09" to mapOf("com.old" to minute), "2027-01-02" to mapOf("com.future" to minute)),
      labels = mapOf("com.a" to "Alpha", "com.old" to "Old", "com.future" to "Future"),
      gone = setOf("2026-12-10", "2026-12-01"),
    )
    assertEquals(12, history.missing(finished).size)
    val pruned = history.pruned(finished)
    assertEquals(UsageHistory(mapOf("2026-12-23" to mapOf("com.a" to 5 * minute)), mapOf("com.a" to "Alpha"), setOf("2026-12-10")), pruned)
    assertEquals("the document", pruned, UsageHistory.fromJson(JSONObject(pruned.toJson().toString())))
    assertEquals(UsageHistory(), UsageHistory.fromJson(JSONObject()))
  }

  // The comparison (the Swift cases)

  @Test
  fun `the last days against as many before them`() {
    val comparison = full(recent = mapOf("a" to 10 * minute, "b" to 30 * minute), earlier = mapOf("a" to 30 * minute, "c" to 5 * minute)).comparison(finished, 7)!!
    assertEquals(
      "used less: the biggest change first, an app that is no longer there included",
      listOf(AppChange("a", 140 * minute, 70 * minute), AppChange("c", 35 * minute, 0)),
      comparison.changes(down = true, minChangeMs = 10 * minute),
    )
    assertEquals("used more", listOf(AppChange("b", 210 * minute, 210 * minute)), comparison.changes(down = false, minChangeMs = 10 * minute))
  }

  @Test
  fun `a change counts from the minimum on, no change never, and ties are in a fixed order`() {
    val comparison = UsageComparison(
      recentMs = mapOf("same" to 60 * minute, "z" to 0, "m" to 0, "just" to 50 * minute, "under" to 50 * minute + 1),
      earlierMs = mapOf("same" to 60 * minute, "z" to 20 * minute, "m" to 20 * minute, "just" to 60 * minute, "under" to 60 * minute),
    )
    assertEquals(listOf("m", "z", "just"), comparison.changes(true, 10 * minute).map { it.packageName })
    assertTrue("a minimum of zero still lists no unchanged app", comparison.changes(false, 0).isEmpty())
  }

  @Test
  fun `one missing day is no comparison, never a zero`() {
    val whole = full(mapOf("a" to minute), mapOf("a" to minute))
    val holed = whole.copy(days = whole.days - "2026-12-15")
    assertNull(holed.comparison(finished, 7))
    assertEquals(13, holed.stored(finished, 7))
    assertEquals("three days need six", 6, holed.stored(finished, 3))
    assertEquals(3 * minute, holed.comparison(finished, 3)!!.recentMs["a"])
    assertNull(whole.comparison(finished, 0))
    assertNull("more days than are kept", whole.comparison(finished, 8))
    assertEquals("the next day the window moves on", 13, whole.stored(UsageHistory.finishedDays(now + 24 * 3_600_000L, PARIS), 7))
  }

  @Test
  fun `a home app is never a change`() {
    val comparison = full(mapOf("com.home" to 60 * minute), mapOf("a" to 60 * minute)).comparison(finished, 7) { filter.counts(it, null) }!!
    assertTrue(comparison.changes(false, 0).isEmpty())
    assertEquals(listOf("a"), comparison.changes(true, 0).map { it.packageName })
  }

  @Test
  fun `another time zone keeps the stored dates`() {
    val history = full(mapOf("a" to minute), mapOf("a" to minute))
    val tokyo = UsageHistory.finishedDays(now, TimeZone.getTimeZone("Asia/Tokyo"))
    assertEquals("still the 24th there", finished.map { it.date }, tokyo.map { it.date })
    assertTrue(history.missing(tokyo).isEmpty())
  }
}
