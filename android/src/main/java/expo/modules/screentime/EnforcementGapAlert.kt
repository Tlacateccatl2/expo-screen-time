package expo.modules.screentime

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * `setEnforcementGapAlert`: ONE local notification, in the caller's words,
 * when blocks that are meant to hold right now stopped being enforced. The
 * recorder ([EnforcementGapRecorder]) asks [observe] after every fold that
 * can open or close a gap, from either process, and acts on the answer
 * ([EnforcementGapAlertNotifier]); the whole state lives in the store under
 * [DOCUMENT_KEY], so the rules hold across processes and restarts:
 *
 * - only while a block is intended **at this instant**
 *   ([EnforcementIntent]), never for a schedule that starts later;
 * - once per gap ([key]): a gap already told about stays quiet however often
 *   it is observed; once nothing is off (or intended) the notice is
 *   withdrawn and the gap forgotten, so the next one alerts;
 * - at most [DAILY_CAP] a local day;
 * - only when the caller says it may post now (`mayPost`): with the screen
 *   off or the keyguard up a start is refused by design and retried at the
 *   unlock, so an open gap says nothing yet. Nothing is spent then: the
 *   first observation after the unlock decides.
 *
 * Pure Kotlin on purpose, unit-tested in `android/src/test`.
 */
internal data class EnforcementGapAlert(
  val config: Config,
  /** The gap last told about; null once nothing is off. */
  val key: String? = null,
  /** When it posted, Unix ms: what the daily cap counts. */
  val sent: List<Long> = emptyList(),
  /** Posted and not yet read by JS (`drainEnforcementGapAlerts`), oldest first. */
  val undrained: List<Posted> = emptyList(),
) {
  /** Why nothing is enforced; the names are the JS contract's. */
  enum class Reason { usageAccess, overlay, engine }

  /** What is off right now: why, and the gap it is ([key]). */
  data class Off(val reason: Reason, val key: String)

  data class Posted(val at: Long, val reason: Reason)

  /** The caller's words, channel and deep links, posted as they are. */
  data class Config(val title: String, val body: String, val channelId: String? = null, val links: Map<Reason, String> = emptyMap()) {
    fun toJson(): JSONObject = JSONObject()
      .put(TITLE, title)
      .put(BODY, body)
      .put(LINKS, JSONObject().also { json -> links.forEach { (reason, link) -> json.put(reason.name, link) } })
      .also { json -> channelId?.let { json.put(CHANNEL_ID, it) } }
  }

  /** The state after an observation, and what to do about it: post the notice of [post], or [withdraw] the one shown. */
  data class Decision(val alert: EnforcementGapAlert, val post: Reason? = null, val withdraw: Boolean = false)

  fun observe(off: Off?, now: Long, zone: TimeZone, mayPost: Boolean): Decision {
    // A clock set back leaves sends in the future: they would hold the cap for good.
    val recent = sent.filter { it <= now && it >= now - SENT_KEPT_MS }
    if (off == null) return Decision(copy(key = null, sent = recent), withdraw = key != null)
    if (off.key == key || !mayPost || recent.count { sameDay(it, now, zone) } >= DAILY_CAP) return Decision(copy(sent = recent))
    return Decision(
      copy(key = off.key, sent = recent + now, undrained = (undrained + Posted(now, off.reason)).takeLast(MAX_UNDRAINED)),
      post = off.reason,
    )
  }

  fun toJson(): JSONObject = JSONObject()
    .put(CONFIG, config.toJson())
    .put(KEY, key ?: JSONObject.NULL)
    .put(SENT, JSONArray(sent))
    .put(UNDRAINED, JSONArray().also { list -> undrained.forEach { list.put(JSONObject().put(AT, it.at).put(REASON, it.reason.name)) } })

  /** What `setEnforcementGapAlert` was given. */
  sealed class Parsed {
    /** Null: no alert. */
    object None : Parsed()

    data class Valid(val config: Config) : Parsed()

    /** Not a `{ title, body }` object: `INVALID_CONFIG`. */
    object Invalid : Parsed()
  }

  companion object {
    /** The key of the state document this owns. */
    const val DOCUMENT_KEY = "gapAlert"

    /** At most this many alerts a local day. */
    const val DAILY_CAP = 2

    const val SHAPE = "The alert must be { title: string, body: string, androidChannelId?: string, links?: { usageAccess?, overlay?, engine?: string } } or null"

    private const val SENT_KEPT_MS = 2 * 86_400_000L
    private const val MAX_UNDRAINED = 20

    private const val CONFIG = "config"
    private const val KEY = "key"
    private const val SENT = "sent"
    private const val UNDRAINED = "undrained"
    private const val AT = "at"
    private const val REASON = "reason"
    private const val TITLE = "title"
    private const val BODY = "body"
    private const val CHANNEL_ID = "androidChannelId"
    private const val LINKS = "links"

    /**
     * What is off now, or null: nothing while no block is [intended] at this
     * instant. A revoked permission first (usage access, then the overlay:
     * each stops the engine's work on its own), then an engine that is down.
     * The `otherProfiles` gaps are not news of this kind: the main profile
     * is still enforced.
     */
    fun off(tracker: EnforcementGapTracker, missing: Set<PermissionSteps.StepId>, intended: Boolean): Off? {
      if (!intended) return null
      if (tracker.hasOpenPermissionGap) {
        if (PermissionSteps.StepId.usageAccess in missing) return Off(Reason.usageAccess, Reason.usageAccess.name)
        if (PermissionSteps.StepId.overlay in missing) return Off(Reason.overlay, Reason.overlay.name)
      }
      // The origin, not `from`: settling moves an open gap's `from` on.
      val open = tracker.gaps.filter { it.isEngineFamily && it.isOpen }.minByOrNull { it.origin } ?: return null
      return Off(Reason.engine, "${Reason.engine.name}:${open.origin}")
    }

    fun parse(value: Any?): Parsed {
      if (value == null || value == JSONObject.NULL) return Parsed.None
      val map = value as? Map<*, *> ?: return Parsed.Invalid
      val title = map[TITLE] as? String ?: return Parsed.Invalid
      val body = map[BODY] as? String ?: return Parsed.Invalid
      val channel = map[CHANNEL_ID]
      if (channel != null && channel !is String) return Parsed.Invalid
      val links = map[LINKS] ?: emptyMap<String, Any?>()
      if (links !is Map<*, *>) return Parsed.Invalid
      val byReason = LinkedHashMap<Reason, String>()
      for (reason in Reason.values()) {
        val link = links[reason.name] ?: continue
        if (link !is String) return Parsed.Invalid
        if (link.isNotEmpty()) byReason[reason] = link
      }
      return Parsed.Valid(Config(title, body, (channel as? String)?.takeIf { it.isNotEmpty() }, byReason))
    }

    /** The stored alert, or null: none was set, or it is malformed (then nothing alerts). */
    fun load(document: JSONObject): EnforcementGapAlert? {
      val json = document.optJSONObject(DOCUMENT_KEY) ?: return null
      val config = json.optJSONObject(CONFIG) ?: return null
      val title = config.opt(TITLE) as? String ?: return null
      val body = config.opt(BODY) as? String ?: return null
      val links = config.optJSONObject(LINKS)
      val sent = json.optJSONArray(SENT)
      val undrained = json.optJSONArray(UNDRAINED)
      return EnforcementGapAlert(
        config = Config(
          title,
          body,
          (config.opt(CHANNEL_ID) as? String)?.takeIf { it.isNotEmpty() },
          Reason.values().mapNotNull { reason -> (links?.opt(reason.name) as? String)?.let { reason to it } }.toMap(),
        ),
        key = json.opt(KEY) as? String,
        sent = (0 until (sent?.length() ?: 0)).mapNotNull { (sent!!.opt(it) as? Number)?.toLong() },
        undrained = (0 until (undrained?.length() ?: 0)).mapNotNull { index ->
          val entry = undrained!!.optJSONObject(index) ?: return@mapNotNull null
          val at = (entry.opt(AT) as? Number)?.toLong() ?: return@mapNotNull null
          val reason = Reason.values().firstOrNull { it.name == entry.opt(REASON) } ?: return@mapNotNull null
          Posted(at, reason)
        },
      )
    }

    fun store(document: JSONObject, alert: EnforcementGapAlert?) {
      if (alert == null) document.remove(DOCUMENT_KEY) else document.put(DOCUMENT_KEY, alert.toJson())
    }

    private fun sameDay(a: Long, b: Long, zone: TimeZone): Boolean {
      val first = Calendar.getInstance(zone).apply { timeInMillis = a }
      val second = Calendar.getInstance(zone).apply { timeInMillis = b }
      return first.get(Calendar.YEAR) == second.get(Calendar.YEAR) && first.get(Calendar.DAY_OF_YEAR) == second.get(Calendar.DAY_OF_YEAR)
    }
  }
}
