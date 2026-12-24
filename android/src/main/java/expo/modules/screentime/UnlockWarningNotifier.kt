package expo.modules.screentime

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.util.Log

/**
 * Posts and withdraws the [UnlockWarning] notices: the Android wiring of the
 * pure core. The engine posts (a grant's consumption reached the threshold)
 * and withdraws (a budget spent or expired); the module withdraws on a
 * renewal, `relock`, `blockSelection` and `unblockAll`, and the shield on a
 * snooze press that replaces a targeted grant. Notifications belong to the
 * package, so any of its processes reaches the same notice by its tag.
 *
 * Never throws and never asks for anything: `POST_NOTIFICATIONS` is the
 * app's to request (the library manifest already declares it). Without it,
 * or with the app's notifications turned off, nothing is posted and the
 * unlock runs the same.
 */
internal object UnlockWarningNotifier {
  private const val TAG = "ExpoScreenTime"

  /** Post [warning] under [tag], replacing any notice with that tag. */
  fun post(context: Context, tag: String, warning: UnlockWarning) {
    try {
      val manager = context.getSystemService(NotificationManager::class.java) ?: return
      if (!manager.areNotificationsEnabled()) {
        Log.i(TAG, "unlock warning not posted (${LogNames.app(context, tag)}): notifications are off for the app")
        return
      }
      val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Notification.Builder(context, channel(context, manager, warning.channelId))
      } else {
        @Suppress("DEPRECATION")
        Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL)
      }
      val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
        PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
      }
      val notification = builder
        .setSmallIcon(R.drawable.expo_st_notice)
        .setContentTitle(warning.title)
        .setContentText(warning.body)
        .setStyle(Notification.BigTextStyle().bigText(warning.body))
        .setCategory(Notification.CATEGORY_REMINDER)
        .setAutoCancel(true)
        .setContentIntent(launch)
        .build()
      manager.notify(tag, UnlockWarning.NOTIFICATION_ID, notification)
      Log.i(TAG, "unlock warning posted (${LogNames.app(context, tag)})")
    } catch (e: Exception) {
      // A SecurityException on a build that lost the permission, a channel
      // the system refused: the unlock never depends on the notice.
      Log.w(TAG, "unlock warning not posted (${LogNames.app(context, tag)}): ${e.javaClass.simpleName}: ${e.message}")
    }
  }

  /** Withdraw the notices of [tags]. */
  fun cancel(context: Context, vararg tags: String) {
    try {
      val manager = context.getSystemService(NotificationManager::class.java) ?: return
      for (tag in tags) manager.cancel(tag, UnlockWarning.NOTIFICATION_ID)
    } catch (e: Exception) {
      Log.w(TAG, "unlock warning not withdrawn: ${e.javaClass.simpleName}: ${e.message}")
    }
  }

  /** Withdraw every unlock warning shown: the whole-block one and every target's (`relock`, `blockSelection`, `unblockAll`). */
  fun cancelAll(context: Context) {
    try {
      val manager = context.getSystemService(NotificationManager::class.java) ?: return
      manager.cancel(UnlockWarning.UNLOCK_TAG, UnlockWarning.NOTIFICATION_ID)
      manager.activeNotifications
        .filter { it.id == UnlockWarning.NOTIFICATION_ID && it.tag?.startsWith(UnlockWarning.SNOOZE_TAG_PREFIX) == true }
        .forEach { manager.cancel(it.tag, it.id) }
    } catch (e: Exception) {
      Log.w(TAG, "unlock warnings not withdrawn: ${e.javaClass.simpleName}: ${e.message}")
    }
  }

  private fun channel(context: Context, manager: NotificationManager, requested: String?): String =
    NoticeChannels.resolve(context, manager, requested, UnlockWarning.DEFAULT_CHANNEL_ID, R.string.expo_st_unlock_warning_channel)
}
