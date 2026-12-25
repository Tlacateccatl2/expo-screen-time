package expo.modules.screentime

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When a threshold event's `notice` is shown and taken down: "5 minutes left"
 * at 10 minutes of a 15-minute daily limit. The posting itself
 * (`ThresholdNoticeNotifier`) is the device's. The rules are the Swift
 * `ThresholdNotice`'s (section "ThresholdNotice" of `scripts/swift-tests`).
 */
class ThresholdNoticeTest {
  private val apps = Selection(applications = setOf("com.insta"))
  private val other = Selection(applications = setOf("com.maps"))
  private val selections: (String) -> Selection? = { id -> mapOf("APPS" to apps, "OTHER" to other)[id] }
  private val notice = ThresholdNotice("Almost", "Less than 5 minutes left")
  private val tag = ThresholdNotice.tag("day", "soon")

  private fun event(name: String, minutes: Int, block: Boolean, notice: ThresholdNotice? = null, selectionId: String = "APPS", past: Boolean = false) = mapOf(
    "eventName" to name, "selectionId" to selectionId, "threshold" to minutes * 60.0, "includesPastActivity" to past, "blockOnThreshold" to block,
    "notice" to notice?.let { mapOf("title" to it.title, "body" to it.body) },
  )

  private fun config(vararg events: Map<String, Any?>): MonitoringConfig = MonitoringValidation.validate(
    mapOf(
      "activityName" to "day",
      "schedule" to mapOf("intervalStart" to mapOf("hour" to 0.0, "minute" to 0.0), "intervalEnd" to mapOf("hour" to 23.0, "minute" to 59.0), "repeats" to true),
      "events" to events.toList(),
    ),
    selections, emptySet(),
  )

  private val limit = arrayOf(event("limit", 15, block = true), event("soon", 10, block = false, notice = notice))

  private fun t(h: Int, m: Int = 0, day: Int = 24) = at(2026, 12, day, h, m)
  private fun resumed(at: Long, pkg: String = "com.insta") = UsageEvent(at, pkg, UsageEventKind.ACTIVITY_RESUMED, "Main")
  private fun paused(at: Long, pkg: String = "com.insta") = UsageEvent(at, pkg, UsageEventKind.ACTIVITY_PAUSED, "Main")
  private fun MonitoringState.advance(now: Long, vararg usage: UsageEvent) = advance(now, UTC, usage.toList(), now, selections)
  private fun MonitoringState.register(config: MonitoringConfig, now: Long) = start(config, now, UTC, selections)
  private fun MonitoringState.persisted() = MonitoringState.fromJson(JSONObject(toJson().toString()))
  private fun MonitoringState.Result.shade() = NoticeChange.settle(notices)

  /** The day with ten minutes used: the notice is up. */
  private fun told(vararg events: Map<String, Any?> = limit): MonitoringState {
    val started = MonitoringState().register(config(*events), t(10)).state
    val result = started.advance(t(10, 10), resumed(t(10)))
    assertEquals(listOf(NoticeChange.Post(tag, notice)), result.shade())
    return result.state
  }

  @Test
  fun `posted once when its threshold is reached, and taken down by the block`() {
    val state = told()
    assertTrue("once", state.advance(t(10, 12)).shade().isEmpty())
    assertTrue("and after a restart", state.persisted().advance(t(10, 12)).shade().isEmpty())
    val blocked = state.advance(t(10, 15))
    assertEquals(listOf(NoticeChange.Withdraw(tag)), blocked.shade())
    assertTrue("nothing after the block", blocked.state.advance(t(11)).shade().isEmpty())
  }

  @Test
  fun `registering the same limits again does not tell twice in the same day`() {
    val state = told()
    val again = state.register(config(*limit), t(10, 11))
    assertTrue("the notice stays as it is", again.shade().isEmpty())
    val reached = again.state.persisted().advance(t(10, 21), paused(t(10, 11)), resumed(t(10, 11)))
    assertTrue("the threshold is reached again, silently", reached.recorded.any { it.eventName == "soon" } && reached.shade().isEmpty())
    // The next day it is told again.
    val tomorrow = reached.state.advance(t(8, day = 25), paused(t(10, 21))).state.advance(t(8, 10, day = 25), resumed(t(8, day = 25)))
    assertEquals(listOf(NoticeChange.Post(tag, notice)), tomorrow.shade())
  }

  @Test
  fun `a limit already reached says nothing about five minutes left`() {
    // Both thresholds pass in one step (an app used for an hour before the engine looked).
    val late = MonitoringState().register(config(*limit), t(10)).state.advance(t(11), resumed(t(10)))
    assertEquals(setOf("limit", "soon"), late.recorded.mapNotNull { it.eventName }.toSet())
    assertTrue(late.shade().isEmpty())
    // The order the events were registered in changes nothing.
    val reversed = MonitoringState().register(config(*limit.reversedArray()), t(10)).state.advance(t(11), resumed(t(10)))
    assertTrue(reversed.shade().isEmpty())
    // Nor does a day replayed step by step after a restart: posted and withdrawn is never shown.
    val replay = listOf(NoticeChange.Post(tag, notice), NoticeChange.Withdraw(tag))
    assertEquals(listOf(NoticeChange.Withdraw(tag)), NoticeChange.settle(replay))
  }

  @Test
  fun `usage before the registration counts, as it does for the limit`() {
    val past = arrayOf(event("limit", 15, block = true, past = true), event("soon", 10, block = false, notice = notice, past = true))
    val started = MonitoringState().register(config(*past), t(10))
    var state = started.state
    val changes = ArrayList<NoticeChange>()
    for (request in started.historyRequests) {
      val result = state.backfill(request, listOf(resumed(t(9)), paused(t(9, 12))), t(10), selections)
      state = result.state
      changes.addAll(result.notices)
    }
    assertEquals("12 minutes before: told now", listOf(NoticeChange.Post(tag, notice)), NoticeChange.settle(changes))
  }

  @Test
  fun `the end of the day, a stop and a limit removed or changed take it down`() {
    val down = listOf(NoticeChange.Withdraw(tag))
    assertEquals("midnight", down, told().advance(t(0, 1, day = 25), paused(t(10, 11))).shade())
    assertEquals("stopMonitoring", down, told().stop("day", t(10, 11)).shade())
    assertEquals("stopAllMonitoring", down, told().stopAll(t(10, 11)).shade())
    assertEquals("the limit deleted, others kept", down, told().register(config(event("maps", 15, block = true, selectionId = "OTHER")), t(10, 11)).shade())
    val longer = config(event("limit", 60, block = true), event("soon", 55, block = false, notice = notice))
    assertEquals("the limit made longer: five minutes left is no longer so", down, told().register(longer, t(10, 11)).shade())
  }

  @Test
  fun `only a block on the same apps says it better`() {
    val both = arrayOf(event("maps", 1, block = true, selectionId = "OTHER"), *limit)
    val started = MonitoringState().register(config(*both), t(10)).state
    val maps = started.advance(t(10, 2), resumed(t(10), "com.maps"), paused(t(10, 2), "com.maps"))
    assertEquals(listOf("maps"), maps.recorded.mapNotNull { it.eventName })
    assertEquals("the other limit's block changes nothing", listOf(NoticeChange.Post(tag, notice)), maps.state.advance(t(10, 13), resumed(t(10, 3))).shade())
  }

  @Test
  fun `without a notice nothing is asked of the shade`() {
    val plain = MonitoringState().register(config(event("limit", 15, block = true)), t(10))
    assertTrue(plain.notices.isEmpty())
    val fired = plain.state.advance(t(10, 15), resumed(t(10)))
    assertTrue(fired.notices.isEmpty())
    assertTrue(fired.state.intervals.getValue("day").noticed.isEmpty())
  }

  @Test
  fun `tags keep names apart`() {
    assertNotEquals(ThresholdNotice.tag("a:b", "c"), ThresholdNotice.tag("a", "b:c"))
  }
}
