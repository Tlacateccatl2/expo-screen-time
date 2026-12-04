package expo.modules.screentime

import org.json.JSONObject

/**
 * The `warning` option of `temporaryUnlock`: ONE local notification, with
 * the caller's text, once [secondsLeft] seconds of use remain on the grant
 * (the whole-block [UnlockGrant], or a targeted one — a [ShieldSnooze]).
 * The twin of `UnlockWarning` in `ios/BlockComposition.swift`, with the same
 * threshold rule ([threshold]).
 *
 * iOS posts it from the monitor extension on a usage threshold of the
 * grant's meter; here the engine IS the meter: it posts on the first tick
 * where the grant's consumption reaches the threshold ([isDue]), and
 * [posted] travels with the grant in the state store — written before the
 * notification goes out — so the notice fires once, even across engine
 * restarts. Every grant has a fixed notification tag ([UNLOCK_TAG], one per
 * target for a snooze), so a renewal replaces the notice and an end
 * withdraws it (`UnlockWarningNotifier`).
 */
internal data class UnlockWarning(
  /** Seconds of use left when the notice is posted; at least 1. */
  val secondsLeft: Int,
  val title: String,
  val body: String,
  /** The caller's channel (`androidChannelId`); null: the library's. */
  val channelId: String? = null,
  /** The engine has posted this grant's notice. */
  val posted: Boolean = false,
) {
  /** The seconds of use the notice is due at for [budgetSeconds], or null for none ([threshold]). */
  fun threshold(budgetSeconds: Int): Int? = threshold(budgetSeconds, secondsLeft)

  /**
   * Whether a grant of [budgetSeconds] that has consumed [consumedSeconds]
   * must post its notice now: not posted yet, the threshold reached, budget
   * left (a spent grant re-shields instead).
   */
  fun isDue(budgetSeconds: Int, consumedSeconds: Int): Boolean {
    if (posted) return false
    val at = threshold(budgetSeconds) ?: return false
    return consumedSeconds >= at && consumedSeconds < UsageMeter.budget(budgetSeconds)
  }

  fun toJson(): JSONObject = JSONObject()
    .put(SECONDS_LEFT, secondsLeft)
    .put(TITLE, title)
    .put(BODY, body)
    .also { json -> channelId?.let { json.put(CHANNEL_ID, it) } }
    .put(POSTED, posted)

  /** What the `warning` option held, as it arrived from JS. */
  sealed class Parsed {
    /** No option (absent or null): no warning. */
    object None : Parsed()

    data class Valid(val warning: UnlockWarning) : Parsed()

    /** Not a `{ secondsLeft, title, body }` object: `INVALID_CONFIG`. */
    object Invalid : Parsed()
  }

  companion object {
    /** The notification tag of the whole-block unlock's warning. */
    const val UNLOCK_TAG = "expo_st_unlock_warning"

    /** Prefix of a targeted grant's tag: one per target (`<prefix><package>`). */
    const val SNOOZE_TAG_PREFIX = "expo_st_snooze_warning:"

    /** The notification id every warning is posted under; the tag tells them apart. */
    const val NOTIFICATION_ID = 0x5357 // "SW"

    /** The library's channel, used when the caller names none or one that does not exist. */
    const val DEFAULT_CHANNEL_ID = "expo_st_unlock_warning"

    private const val SECONDS_LEFT = "secondsLeft"
    private const val TITLE = "title"
    private const val BODY = "body"
    private const val CHANNEL_ID = "androidChannelId"
    private const val POSTED = "posted"

    /** The fixed tag of the warning of a snooze over [token] (a package name). */
    fun snoozeTag(token: String): String = SNOOZE_TAG_PREFIX + token

    /**
     * The seconds of use the warning is due at for [budgetSeconds] (after
     * the floor), or null for none: none when the budget is not longer than
     * [secondsLeft]; never before the metering floor (the iOS rule, where
     * usage thresholds are unreliable under it — kept here for one
     * behaviour on both platforms), and none if that leaves no room before
     * the budget's end.
     */
    fun threshold(budgetSeconds: Int, secondsLeft: Int): Int? {
      val budget = UsageMeter.budget(budgetSeconds)
      if (secondsLeft <= 0 || budget <= secondsLeft) return null
      val at = maxOf(UsageMeter.FLOOR_SECONDS, budget - secondsLeft)
      return at.takeIf { it < budget }
    }

    /**
     * Parse the JS `warning` option: `secondsLeft` any finite number of at
     * least 1 (fractions dropped), `title` and `body` strings,
     * `androidChannelId` a string when present (an empty one is none).
     */
    fun parse(value: Any?): Parsed {
      if (value == null || value == JSONObject.NULL) return Parsed.None
      val map = value as? Map<*, *> ?: return Parsed.Invalid
      val title = map["title"] as? String ?: return Parsed.Invalid
      val body = map["body"] as? String ?: return Parsed.Invalid
      val secondsLeft = UsageMeter.seconds(map["secondsLeft"])?.takeIf { it >= 1 } ?: return Parsed.Invalid
      val channel = map["androidChannelId"]
      if (channel != null && channel != JSONObject.NULL && channel !is String) return Parsed.Invalid
      return Parsed.Valid(UnlockWarning(secondsLeft, title, body, (channel as? String)?.takeIf { it.isNotEmpty() }))
    }

    /**
     * The warning a grant record holds, or null when there is none or it
     * is malformed (then the grant runs on without a notice). Strings are
     * read with `opt(…) as? String`: `optString` turns a JSON null into "null".
     */
    fun fromJson(json: JSONObject?): UnlockWarning? {
      if (json == null) return null
      val title = json.opt(TITLE) as? String ?: return null
      val body = json.opt(BODY) as? String ?: return null
      val secondsLeft = JsonNumbers.int(json.opt(SECONDS_LEFT))?.takeIf { it >= 1 } ?: return null
      val channel = (json.opt(CHANNEL_ID) as? String)?.takeIf { it.isNotEmpty() }
      return UnlockWarning(secondsLeft, title, body, channel, json.opt(POSTED) == true)
    }
  }
}
