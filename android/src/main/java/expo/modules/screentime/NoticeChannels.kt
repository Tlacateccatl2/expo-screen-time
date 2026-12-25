package expo.modules.screentime

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log

/** The channel a notice posted in the caller's words goes on ([UnlockWarningNotifier], [ThresholdNoticeNotifier], [EnforcementGapAlertNotifier]). */
internal object NoticeChannels {
  /**
   * The caller's channel when the app created it, else the library's own
   * [fallback], created here if missing (high importance: these notices are
   * about something happening now).
   */
  fun resolve(context: Context, manager: NotificationManager, requested: String?, fallback: String, fallbackName: Int): String {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return fallback
    if (requested != null && manager.getNotificationChannel(requested) != null) return requested
    if (requested != null) Log.w(EngineController.TAG, "no notification channel '$requested'; using $fallback")
    if (manager.getNotificationChannel(fallback) == null) {
      manager.createNotificationChannel(NotificationChannel(fallback, context.getString(fallbackName), NotificationManager.IMPORTANCE_HIGH))
    }
    return fallback
  }
}
