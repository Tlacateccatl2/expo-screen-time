package expo.modules.screentime

import expo.modules.screentime.EnforcementGapAlert.Config
import expo.modules.screentime.EnforcementGapAlert.Off
import expo.modules.screentime.EnforcementGapAlert.Parsed
import expo.modules.screentime.EnforcementGapAlert.Posted
import expo.modules.screentime.EnforcementGapAlert.Reason
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the "nothing is enforced" notice is posted, and when it is withdrawn. */
class EnforcementGapAlertTest {
  private val config = Config("Shields are off.", "Tap to fix.", "shields", mapOf(Reason.engine to "app://health"))
  private val alert = EnforcementGapAlert(config)
  private val noon = at(2026, 11, 4, 12, 0, zone = PARIS)
  private val engine = Off(Reason.engine, "engine:1")

  private fun EnforcementGapAlert.see(off: Off?, now: Long = noon, mayPost: Boolean = true) = observe(off, now, PARIS, mayPost)

  // MARK: What is off

  private val started = EnforcementGapTracker().engineStarted(noon, 42, emptyList(), "app:screentime", null, 1)
  private val usage = PermissionSteps.StepId.usageAccess
  private val overlay = PermissionSteps.StepId.overlay

  private fun revoked(vararg missing: PermissionSteps.StepId): EnforcementGapAlert.Off? {
    val granted = setOf(usage, overlay)
    val tracker = started.observePermissions(granted, noon).observePermissions(granted - missing.toSet(), noon + 1_000)
    return EnforcementGapAlert.off(tracker, missing.toSet(), intended = true)
  }

  @Test
  fun `a revoked permission is off for its own reason, usage access first`() {
    assertEquals(Reason.usageAccess, revoked(usage)?.reason)
    assertEquals(Reason.overlay, revoked(overlay)?.reason)
    assertEquals(Reason.usageAccess, revoked(usage, overlay)?.reason)
    assertNull("everything granted", revoked())
  }

  @Test
  fun `a refused start is the engine's gap, and settling it does not make it another one`() {
    val refused = started.engineRefused(noon + 5_000, "start:X")
    val off = EnforcementGapAlert.off(refused, emptySet(), intended = true)
    assertEquals(Reason.engine, off?.reason)
    val settled = refused.settle(noon + 600_000, EnforcementIntent.ALWAYS)
    assertEquals(off, EnforcementGapAlert.off(settled, emptySet(), intended = true))
    val back = settled.engineStarted(noon + 900_000, 43, emptyList(), "app:screentime", null, 1)
    assertNull("the engine is back", EnforcementGapAlert.off(back, emptySet(), intended = true))
  }

  @Test
  fun `nothing is off while no block is meant to hold`() {
    assertNull(EnforcementGapAlert.off(started.engineRefused(noon, "start:X"), setOf(usage), intended = false))
  }

  @Test
  fun `a gap of the other profiles only is not an alert`() {
    val tracker = started
      .observeAccessibility(noon, enabled = true, bound = true, blocked = false, intent = EnforcementIntent.ALWAYS, declared = true)
      .observeAccessibility(noon + 60_000, enabled = false, bound = false, blocked = false, intent = EnforcementIntent.ALWAYS, declared = true)
    assertTrue(tracker.hasOpenAccessibilityGap)
    assertNull(EnforcementGapAlert.off(tracker, emptySet(), intended = true))
  }

  // MARK: The rule

  @Test
  fun `one alert per gap, however often it is seen`() {
    val first = alert.see(engine)
    assertEquals(Reason.engine, first.post)
    val again = first.alert.see(engine, noon + 60_000)
    assertNull(again.post)
    assertFalse(again.withdraw)
    assertEquals(listOf(Posted(noon, Reason.engine)), again.alert.undrained)
  }

  @Test
  fun `a gap that closes withdraws the notice once, and the next gap alerts`() {
    val closed = alert.see(engine).alert.see(null, noon + 60_000)
    assertTrue(closed.withdraw)
    assertNull(closed.post)
    assertFalse("nothing left to withdraw", closed.alert.see(null, noon + 120_000).withdraw)
    assertEquals(Reason.engine, closed.alert.see(Off(Reason.engine, "engine:2"), noon + 180_000).post)
  }

  @Test
  fun `locked or dark, nothing is posted or spent, and the unlock decides`() {
    val locked = alert.see(engine, mayPost = false)
    assertNull(locked.post)
    assertEquals(alert, locked.alert)
    assertNull("revived at the unlock: no alert at all", locked.alert.see(null, noon + 1_000).post)
    assertEquals("still down at the unlock", Reason.engine, locked.alert.see(engine, noon + 1_000).post)
  }

  @Test
  fun `two a local day, and a new day starts over`() {
    var state = alert
    val posted = (1..4).count { index ->
      val seen = state.see(Off(Reason.engine, "engine:$index"), noon + index * 60_000)
      state = seen.alert
      seen.post != null
    }
    assertEquals(EnforcementGapAlert.DAILY_CAP, posted)
    val evening = at(2026, 11, 4, 23, 59, zone = PARIS)
    val midnight = at(2026, 11, 5, 0, 1, zone = PARIS)
    assertNull(state.see(Off(Reason.overlay, "overlay"), evening).post)
    assertEquals(Reason.overlay, state.see(Off(Reason.overlay, "overlay"), midnight).post)
  }

  @Test
  fun `a clock set back does not hold the cap with sends in the future`() {
    val state = alert.copy(sent = listOf(noon + 3_600_000, noon + 7_200_000))
    assertEquals(Reason.engine, state.see(engine).post)
  }

  // MARK: The option and the store

  @Test
  fun `the config is the caller's words, or invalid`() {
    val valid = EnforcementGapAlert.parse(mapOf("title" to "T", "body" to "B", "androidChannelId" to "c", "links" to mapOf("overlay" to "app://x", "engine" to "")))
    assertEquals(Parsed.Valid(Config("T", "B", "c", mapOf(Reason.overlay to "app://x"))), valid)
    assertEquals(Parsed.Valid(Config("T", "B")), EnforcementGapAlert.parse(mapOf("title" to "T", "body" to "B")))
    assertEquals(Parsed.None, EnforcementGapAlert.parse(null))
    for (bad in listOf("text", mapOf("title" to "T"), mapOf("title" to "T", "body" to 1), mapOf("title" to "T", "body" to "B", "androidChannelId" to 1), mapOf("title" to "T", "body" to "B", "links" to "x"), mapOf("title" to "T", "body" to "B", "links" to mapOf("engine" to 1)))) {
      assertEquals("$bad", Parsed.Invalid, EnforcementGapAlert.parse(bad))
    }
  }

  @Test
  fun `the state survives the document, and a malformed one alerts nothing`() {
    val document = JSONObject()
    assertNull(EnforcementGapAlert.load(document))
    val state = alert.see(engine).alert
    EnforcementGapAlert.store(document, state)
    assertEquals(state, EnforcementGapAlert.load(JSONObject(document.toString())))
    EnforcementGapAlert.store(document, null)
    assertFalse(document.has(EnforcementGapAlert.DOCUMENT_KEY))
    assertNull(EnforcementGapAlert.load(JSONObject("""{"gapAlert":{"config":{"title":1,"body":"B"}}}""")))
  }
}
