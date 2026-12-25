package expo.modules.screentime

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.util.Log

/**
 * One reminder in the caller's words ([UnlockWarningNotifier],
 * [ThresholdNoticeNotifier]): tapping it opens the app. Never throws and
 * never asks for anything: `POST_NOTIFICATIONS` is the app's to request (the
 * library manifest already declares it). Without it, or with the app's
 * notifications turned off, nothing is posted.
 */
internal object NoticePoster {
  private const val TAG = EngineController.TAG

  /** Posts under [tag] and [id], replacing any notice with them. [what] names it in the log, which never says for which app. */
  fun post(context: Context, tag: String, id: Int, title: String, body: String, what: String, channel: (NotificationManager) -> String) {
    try {
      val manager = context.getSystemService(NotificationManager::class.java) ?: return
      if (!manager.areNotificationsEnabled()) {
        Log.i(TAG, "$what not posted (${LogNames.app(context, tag)}): notifications are off for the app")
        return
      }
      val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Notification.Builder(context, channel(manager))
      } else {
        @Suppress("DEPRECATION")
        Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL)
      }
      val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
        PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
      }
      val notification = builder
        .setSmallIcon(R.drawable.expo_st_notice)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(Notification.BigTextStyle().bigText(body))
        .setCategory(Notification.CATEGORY_REMINDER)
        .setAutoCancel(true)
        .setContentIntent(launch)
        .build()
      manager.notify(tag, id, notification)
      Log.i(TAG, "$what posted (${LogNames.app(context, tag)})")
    } catch (e: Exception) {
      // A SecurityException on a build that lost the permission, a channel
      // the system refused: nothing depends on the notice.
      Log.w(TAG, "$what not posted (${LogNames.app(context, tag)}): ${e.javaClass.simpleName}: ${e.message}")
    }
  }

  fun cancel(context: Context, tag: String, id: Int, what: String) {
    try {
      context.getSystemService(NotificationManager::class.java)?.cancel(tag, id)
    } catch (e: Exception) {
      Log.w(TAG, "$what not withdrawn: ${e.javaClass.simpleName}: ${e.message}")
    }
  }
}
