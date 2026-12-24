package expo.modules.screentime

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log

/**
 * Posts and withdraws the [EnforcementGapAlert] notice: the Android wiring
 * of the pure core, from whichever process observed the gap. One tag, so
 * there is never more than one on screen.
 *
 * Never throws and never asks for anything, like [UnlockWarningNotifier]:
 * `POST_NOTIFICATIONS` is the app's to request (the library manifest
 * already declares it). [canPost] is read before an alert is spent, so one
 * the system would drop does not count against the day.
 */
internal object EnforcementGapAlertNotifier {
  private const val TAG = EngineController.TAG
  private const val NOTIFICATION_TAG = "expo_st_enforcement_gap"
  private const val NOTIFICATION_ID = 0x4741 // "GA"

  /** The library's channel, used when the caller names none or one that does not exist. */
  const val DEFAULT_CHANNEL_ID = "expo_st_enforcement_gap"

  /** Whether a notice would be shown: the app's notifications on, and the channel not turned off. */
  fun canPost(context: Context, config: EnforcementGapAlert.Config): Boolean = try {
    val manager = context.getSystemService(NotificationManager::class.java)
    manager != null && manager.areNotificationsEnabled() && (
      Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
        manager.getNotificationChannel(channel(context, manager, config.channelId))?.importance != NotificationManager.IMPORTANCE_NONE
      )
  } catch (e: Exception) {
    false
  }

  fun post(context: Context, config: EnforcementGapAlert.Config, reason: EnforcementGapAlert.Reason) {
    try {
      val manager = context.getSystemService(NotificationManager::class.java) ?: return
      val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Notification.Builder(context, channel(context, manager, config.channelId))
      } else {
        @Suppress("DEPRECATION")
        Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL)
      }
      val open = target(context, config.links[reason])?.let { intent ->
        PendingIntent.getActivity(context, NOTIFICATION_ID, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
      }
      val notification = builder
        .setSmallIcon(R.drawable.expo_st_notice)
        .setContentTitle(config.title)
        .setContentText(config.body)
        .setStyle(Notification.BigTextStyle().bigText(config.body))
        .setCategory(Notification.CATEGORY_ERROR)
        .setAutoCancel(true)
        .setContentIntent(open)
        .build()
      manager.notify(NOTIFICATION_TAG, NOTIFICATION_ID, notification)
      Log.i(TAG, "enforcement gap alert posted (${reason.name})")
    } catch (e: Exception) {
      Log.w(TAG, "enforcement gap alert not posted (${reason.name}): ${e.javaClass.simpleName}: ${e.message}")
    }
  }

  fun cancel(context: Context) {
    try {
      context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_TAG, NOTIFICATION_ID)
    } catch (e: Exception) {
      Log.w(TAG, "enforcement gap alert not withdrawn: ${e.javaClass.simpleName}: ${e.message}")
    }
  }

  /**
   * What a tap opens: the caller's link, in this app only (the package is
   * set, so no other app can claim it), or the app when there is no link or
   * no activity of this app answers it.
   */
  private fun target(context: Context, link: String?): Intent? {
    if (link != null) {
      val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))
        .setPackage(context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      if (intent.resolveActivity(context.packageManager) != null) return intent
      Log.w(TAG, "enforcement gap alert: no activity of this app opens its link; opening the app")
    }
    return context.packageManager.getLaunchIntentForPackage(context.packageName)
  }

  private fun channel(context: Context, manager: NotificationManager, requested: String?): String =
    NoticeChannels.resolve(context, manager, requested, DEFAULT_CHANNEL_ID, R.string.expo_st_enforcement_gap_channel)
}
