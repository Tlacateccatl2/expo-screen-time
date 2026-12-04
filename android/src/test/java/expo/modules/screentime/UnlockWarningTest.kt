package expo.modules.screentime

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The `warning` option of `temporaryUnlock` as a pure function of the
 * grant's consumption: the threshold rule (shared with the Swift
 * `UnlockWarning`, section "UnlockWarning" of `scripts/swift-tests`), the
 * parse of the JS option, persistence with the grant and the snooze, and the
 * engine's once-only decision. The posting itself (`UnlockWarningNotifier`)
 * is the device's.
 */
class UnlockWarningTest {
  private val t0 = at(2026, 11, 1, 10, 0)
  private val blocked = setOf("com.insta")
  private val oneMinute = UnlockWarning(60, "One minute left", "Then the shield is back.")

  // The threshold rule

  @Test
  fun `the warning is due at budget minus secondsLeft of use`() {
    assertEquals("a 5-minute unlock warns after 4 minutes of use", 240, UnlockWarning.threshold(300, 60))
    assertEquals("a 10-minute unlock warns after 9 minutes of use", 540, UnlockWarning.threshold(600, 60))
    assertEquals(7140, UnlockWarning.threshold(7200, 60))
  }

  @Test
  fun `no warning when the budget is not longer than secondsLeft`() {
    assertNull(UnlockWarning.threshold(60, 60))
    assertNull(UnlockWarning.threshold(45, 60))
    assertNull("the budget floor applies first: 5 s is a 30 s budget", UnlockWarning.threshold(5, 30))
    assertNull(UnlockWarning.threshold(300, 0))
  }

  @Test
  fun `never before the 30 s metering floor, and none if that leaves no room`() {
    assertEquals("60 - 45 = 15 is raised to 30", 30, UnlockWarning.threshold(60, 45))
    assertNull("a 30 s budget has no room before its end", UnlockWarning.threshold(30, 10))
    assertNull("floored budget 30, warning at 30 is the end", UnlockWarning.threshold(5, 1))
    assertEquals(31, UnlockWarning.threshold(61, 30))
  }

  @Test
  fun `isDue - threshold reached, budget left, not posted yet`() {
    assertFalse(oneMinute.isDue(300, 239))
    assertTrue(oneMinute.isDue(300, 240))
    assertTrue("a late tick still posts", oneMinute.isDue(300, 290))
    assertFalse("a spent budget re-shields instead", oneMinute.isDue(300, 300))
    assertFalse("posted once", oneMinute.copy(posted = true).isDue(300, 240))
    assertFalse("no threshold, no warning", oneMinute.isDue(60, 59))
  }

  // The JS option

  @Test
  fun `parse - absent, valid, invalid`() {
    assertEquals(UnlockWarning.Parsed.None, UnlockWarning.parse(null))
    assertEquals(UnlockWarning.Parsed.None, UnlockWarning.parse(JSONObject.NULL))
    assertEquals(
      "JS numbers arrive as doubles",
      UnlockWarning.Parsed.Valid(oneMinute),
      UnlockWarning.parse(mapOf("secondsLeft" to 60.0, "title" to "One minute left", "body" to "Then the shield is back.")),
    )
    assertEquals(
      UnlockWarning.Parsed.Valid(oneMinute.copy(channelId = "reminders")),
      UnlockWarning.parse(mapOf("secondsLeft" to 60, "title" to "One minute left", "body" to "Then the shield is back.", "androidChannelId" to "reminders")),
    )
    assertEquals("fractions dropped", 90, (UnlockWarning.parse(mapOf("secondsLeft" to 90.7, "title" to "", "body" to "")) as UnlockWarning.Parsed.Valid).warning.secondsLeft)
    assertEquals("an empty channel is none", null, (UnlockWarning.parse(mapOf("secondsLeft" to 60, "title" to "t", "body" to "b", "androidChannelId" to "")) as UnlockWarning.Parsed.Valid).warning.channelId)
    val invalid = listOf(
      "not an object" to "60",
      "no title" to mapOf("secondsLeft" to 60, "body" to "b"),
      "no body" to mapOf("secondsLeft" to 60, "title" to "t"),
      "a non-string title" to mapOf("secondsLeft" to 60, "title" to 1, "body" to "b"),
      "no secondsLeft" to mapOf("title" to "t", "body" to "b"),
      "secondsLeft below 1" to mapOf("secondsLeft" to 0.5, "title" to "t", "body" to "b"),
      "a negative secondsLeft" to mapOf("secondsLeft" to -60, "title" to "t", "body" to "b"),
      "a non-finite secondsLeft" to mapOf("secondsLeft" to Double.NaN, "title" to "t", "body" to "b"),
      "a string secondsLeft" to mapOf("secondsLeft" to "60", "title" to "t", "body" to "b"),
      "a non-string channel" to mapOf("secondsLeft" to 60, "title" to "t", "body" to "b", "androidChannelId" to 3),
    )
    for ((case, value) in invalid) assertEquals(case, UnlockWarning.Parsed.Invalid, UnlockWarning.parse(value))
  }

  @Test
  fun `the judge carries the warning, and refuses a malformed one before anything else`() {
    val option = mapOf("secondsLeft" to 60.0, "title" to "One minute left", "body" to "Then the shield is back.")
    assertEquals(
      TemporaryUnlockRequest.Verdict.WholeBlock(300, oneMinute),
      TemporaryUnlockRequest.judge(300, null, hasActiveBlock = true, containsAllowlist = false, warning = option),
    )
    val handle = mapOf("handle" to "QUJD", "type" to "application")
    assertEquals(
      TemporaryUnlockRequest.Verdict.Targeted(300, handle, oneMinute),
      TemporaryUnlockRequest.judge(300, handle, hasActiveBlock = false, containsAllowlist = false, warning = option),
    )
    assertEquals("no option, no warning", TemporaryUnlockRequest.Verdict.WholeBlock(300), TemporaryUnlockRequest.judge(300, null, true, false, warning = null))
    val refused = TemporaryUnlockRequest.judge(300, mapOf("bad" to "target"), hasActiveBlock = false, containsAllowlist = true, warning = mapOf("title" to "t"))
    assertEquals(ScreenTimeException.INVALID_CONFIG, (refused as TemporaryUnlockRequest.Verdict.Refused).refusal.code)
    assertTrue(refused.refusal.message.startsWith("warning must be"))
  }

  // Persistence with the grant and the snooze

  @Test
  fun `the warning round-trips with the grant and the snooze, posted flag included`() {
    val grant = UnlockGrant("G", 300, t0, UsageAccumulator(61_500, t0 + 61_500, true), warning = oneMinute.copy(channelId = "reminders", posted = true))
    assertEquals(grant, UnlockGrant.fromJson(JSONObject(grant.toJson().toString())))
    assertEquals("no warning stays none", UnlockGrant("G", 300, t0), UnlockGrant.fromJson(JSONObject(UnlockGrant("G", 300, t0).toJson().toString())))
    val snooze = ShieldSnooze("S", "application", "com.insta", 180, t0, warning = oneMinute)
    assertEquals(snooze, ShieldSnooze.fromJson(JSONObject(snooze.toJson().toString())))
    val malformed = JSONObject(grant.toJson().toString()).put("warning", JSONObject("""{"title":null,"body":"b","secondsLeft":60}"""))
    assertEquals("a malformed warning is none; the grant runs on", grant.copy(warning = null), UnlockGrant.fromJson(malformed))
  }

  @Test
  fun `a fresh grant never starts posted`() {
    assertFalse(UnlockGrant.grant(300, t0, warning = oneMinute.copy(posted = true)).warning!!.posted)
    assertFalse(ShieldSnooze.grant("S", "application", "com.insta", 300, t0, oneMinute.copy(posted = true))!!.warning!!.posted)
    assertEquals("a pressed snooze has none", null, ShieldSnooze.grant("S", "application", "com.insta", 300, t0)!!.warning)
  }

  @Test
  fun `posting is worth persisting, and the engine's write-back keeps it`() {
    val grant = UnlockGrant("G", 300, t0, UsageAccumulator(240_000, t0 + 240_000, true), warning = oneMinute)
    assertTrue(grant.warningPosted().isWorthPersistingOver(grant))
    assertEquals(grant.warningPosted(), UnlockGrant.merging(stored = grant, metered = grant.warningPosted()))
    val snooze = ShieldSnooze("S", "application", "com.insta", 300, t0, UsageAccumulator(240_000, t0 + 240_000, true), oneMinute)
    assertTrue(snooze.warningPosted().isWorthPersistingOver(snooze))
    val observed = ShieldSnoozes.Observed(listOf(snooze.warningPosted()), emptyList(), changed = true)
    assertEquals(listOf(snooze.warningPosted()), ShieldSnoozes.merging(listOf(snooze), observed))
  }

  // The engine's decision, tick by tick (EngineLoop.meter)

  /** The engine's tick once a second with [packageName] in the foreground; returns the seconds of use at which the notice was posted. */
  private fun run(grant: UnlockGrant, packageName: String, fromMs: Long, seconds: Int): Pair<UnlockGrant, List<Int>> {
    var metered = grant
    val posts = mutableListOf<Int>()
    for (second in 0..seconds) {
      metered = metered.observing(using(fromMs + second * 1_000L, packageName), blocked)
      if (metered.isWarningDue) {
        metered = metered.warningPosted()
        posts += metered.consumedSeconds
      }
    }
    return metered to posts
  }

  @Test
  fun `a 5-minute unlock posts once, after 4 minutes of use, not 4 minutes of clock`() {
    val grant = UnlockGrant.grant(300, t0, "G", warning = oneMinute)
    val (afterTwo, early) = run(grant, "com.insta", t0, 120)
    assertEquals("2 minutes of use: nothing yet", emptyList<Int>(), early)
    val (away, none) = run(afterTwo, "com.maps", t0 + 121_000, 120)
    assertEquals("2 minutes away: the meter pauses, no early notice", emptyList<Int>(), none)
    assertEquals("the second that ended the stretch, then nothing", 121, away.consumedSeconds)
    val (back, posted) = run(away, "com.insta", t0 + 242_000, 125)
    assertEquals("posted once, at 240 s of use", listOf(240), posted)
    assertTrue(back.warning!!.posted)
    val (_, again) = run(back, "com.insta", t0 + 368_000, 50)
    assertEquals("never twice, up to the end of the budget", emptyList<Int>(), again)
  }

  @Test
  fun `a restart reads the posted flag back and does not post again`() {
    val (posted, _) = run(UnlockGrant.grant(300, t0, "G", warning = oneMinute), "com.insta", t0, 245)
    val restarted = UnlockGrant.fromJson(JSONObject(posted.toJson().toString()))!!
    assertFalse(restarted.isWarningDue)
    val (_, again) = run(restarted, "com.insta", t0 + 246_000, 30)
    assertEquals(emptyList<Int>(), again)
  }

  @Test
  fun `a renewal starts a fresh warning`() {
    val (posted, _) = run(UnlockGrant.grant(300, t0, "G", warning = oneMinute), "com.insta", t0, 245)
    assertTrue(posted.warning!!.posted)
    val renewal = UnlockGrant.grant(600, t0 + 250_000, "R", warning = oneMinute)
    val (_, posts) = run(renewal, "com.insta", t0 + 251_000, 560)
    assertEquals("a 10-minute renewal warns at 9 minutes of use", listOf(540), posts)
  }

  @Test
  fun `a snooze with a warning posts once at its own threshold`() {
    var observed = ShieldSnoozes.Observed(listOf(ShieldSnooze.grant("S", "application", "com.insta", 180, t0, oneMinute)!!), emptyList(), changed = false)
    val posts = mutableListOf<Int>()
    for (second in 0..170) {
      observed = ShieldSnoozes.observing(using(t0 + second * 1_000L, "com.insta"), observed.snoozes)
      val due = observed.snoozes.filter { it.isWarningDue }
      posts += due.map { it.consumedSeconds }
      observed = observed.copy(snoozes = observed.snoozes.map { if (it.isWarningDue) it.warningPosted() else it })
    }
    assertEquals(listOf(120), posts)
    assertEquals(UnlockWarning.snoozeTag("com.insta"), observed.snoozes.single().warningTag)
  }
}
