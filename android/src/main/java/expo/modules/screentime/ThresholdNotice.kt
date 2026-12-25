package expo.modules.screentime

import android.content.Context
import org.json.JSONObject

/**
 * The `notice` option of a threshold event: ONE local notification, in the
 * caller's words, when the event reaches its threshold ("5 minutes left",
 * on an event five minutes before the one that blocks). The twin of
 * `ios/ThresholdNotice.swift`, with the same rules, which [MonitoringState]
 * applies:
 *
 * - once per event and occurrence, whatever re-arms the threshold in between
 *   (a config changed, the engine restarted): [ActiveInterval.noticed];
 * - never once a `blockOnThreshold` event of the same activity and selection
 *   has fired: the block says it better;
 * - withdrawn when that event fires, when the interval ends, when the
 *   activity stops, and when the event is gone from the config or changed
 *   (what it said is no longer so).
 *
 * The app's notification permission is the app's to request; without it
 * nothing is shown and monitoring runs the same.
 */
internal data class ThresholdNotice(
  val title: String,
  val body: String,
  /** The caller's channel (`androidChannelId`); null: the library's. */
  val channelId: String? = null,
) {
  fun toJson(): JSONObject = JSONObject()
    .put(TITLE, title)
    .put(BODY, body)
    .also { json -> channelId?.let { json.put(CHANNEL_ID, it) } }

  /** What the `notice` option held, as it arrived from JS. */
  sealed class Parsed {
    /** No option (absent or null): no notice. */
    object None : Parsed()

    data class Valid(val notice: ThresholdNotice) : Parsed()

    /** Not a `{ title, body }` object: `INVALID_CONFIG`. */
    object Invalid : Parsed()
  }

  companion object {
    private const val TITLE = "title"
    private const val BODY = "body"
    private const val CHANNEL_ID = "androidChannelId"
    private const val TAG_PREFIX = "expo_st_threshold_notice:"

    const val SHAPE = "A threshold event's notice must be { title: string, body: string, androidChannelId?: string }"

    /** The notification tag of an event's notice: one per event, so a later one replaces it. The lengths keep two pairs of names apart. */
    fun tag(activityName: String, eventName: String): String = "$TAG_PREFIX${activityName.length}:$activityName:$eventName"

    /** The option as JS sent it, or as the state store kept it. */
    fun parse(value: Any?): Parsed {
      if (value == null || value == JSONObject.NULL) return Parsed.None
      val map = ConfigValues.map(value) ?: return Parsed.Invalid
      val title = map[TITLE] as? String ?: return Parsed.Invalid
      val body = map[BODY] as? String ?: return Parsed.Invalid
      val channel = map[CHANNEL_ID]
      if (channel != null && channel != JSONObject.NULL && channel !is String) return Parsed.Invalid
      return Parsed.Valid(ThresholdNotice(title, body, (channel as? String)?.takeIf { it.isNotEmpty() }))
    }
  }
}

/** What a [MonitoringState] transition asks of the notification shade, acted on only once the state is persisted. */
internal sealed class NoticeChange {
  abstract val tag: String

  data class Post(override val tag: String, val notice: ThresholdNotice) : NoticeChange()

  data class Withdraw(override val tag: String) : NoticeChange()

  companion object {
    /** The last word on each tag: a notice posted and withdrawn in one pass (a restart replaying the day) is never shown. */
    fun settle(changes: List<NoticeChange>): List<NoticeChange> = changes.associateBy { it.tag }.values.toList()
  }
}

/** Posts and withdraws the [ThresholdNotice]s, from the engine process and from the module's. Never throws. */
internal object ThresholdNoticeNotifier {
  private const val NOTIFICATION_ID = 0x544E // "TN"

  /** The library's channel, used when the caller names none or one that does not exist. */
  private const val DEFAULT_CHANNEL_ID = "expo_st_threshold_notice"

  fun apply(context: Context, changes: List<NoticeChange>) {
    for (change in NoticeChange.settle(changes)) {
      when (change) {
        is NoticeChange.Post -> NoticePoster.post(
          context,
          change.tag,
          NOTIFICATION_ID,
          change.notice.title,
          change.notice.body,
          what = "threshold notice",
        ) { manager -> NoticeChannels.resolve(context, manager, change.notice.channelId, DEFAULT_CHANNEL_ID, R.string.expo_st_threshold_notice_channel) }
        is NoticeChange.Withdraw -> NoticePoster.cancel(context, change.tag, NOTIFICATION_ID, what = "threshold notice")
      }
    }
  }
}
