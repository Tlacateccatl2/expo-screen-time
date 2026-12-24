package expo.modules.screentime

import android.content.Context
import android.content.pm.ApplicationInfo

/**
 * App names in the log. Which apps a person blocks, and when they reach for
 * them, is theirs: in a build that is not debuggable the log says [HIDDEN]
 * instead of a package name, and every line keeps its shape, its timings
 * and its reason (so a latency run still reads `shield-drawn target=… at=…`).
 */
internal object LogNames {
  const val HIDDEN = "hidden"

  @Volatile
  private var shown: Boolean? = null

  fun shown(context: Context): Boolean =
    shown ?: ((context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0).also { shown = it }

  /** A package name, a block token or a tag that carries one. */
  fun app(context: Context, name: String?): String = app(name, shown(context))

  /** Several of them: how many, when their names are not shown. */
  fun apps(context: Context, names: Collection<Any?>): String = apps(names, shown(context))

  /** The end of an exception line: PackageManager's messages are package names. */
  fun error(context: Context, e: Throwable): String = error(e, shown(context))

  internal fun app(name: String?, shown: Boolean): String = if (shown) name.toString() else HIDDEN

  internal fun apps(names: Collection<Any?>, shown: Boolean): String = if (shown) names.toString() else "[${names.size} $HIDDEN]"

  internal fun error(e: Throwable, shown: Boolean): String = if (shown) "${e.javaClass.simpleName}: ${e.message}" else e.javaClass.simpleName
}
