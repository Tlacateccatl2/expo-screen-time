package expo.modules.screentime

import android.content.pm.ApplicationInfo

/** One launchable app as [InstalledAppMatch] sees it: its package and the category its developer declared. Neither leaves the native side. */
internal data class InstalledApp(val packageName: String, val category: Int)

/**
 * Which installed apps `addInstalledApps` and `countInstalledApps` pick: the
 * ones on the caller's list of package names, plus the ones that declare one
 * of the asked categories (`android:appCategory`, often left out, so a list
 * has to carry the well-known apps).
 *
 * The list goes from JS to native and only a count and handles come back: JS
 * learns how many apps matched, never which. Pure, unit-tested on a plain JVM.
 */
internal class InstalledAppMatch(private val packages: Set<String>, private val categories: Set<Int>) {
  /** The packages of [apps] that match, in order, minus the [exempt] ones (the picker's rule: [LaunchableApps.selectable]). */
  fun select(apps: List<InstalledApp>, exempt: Set<String>): List<String> = apps
    .filter { it.packageName !in exempt && (it.packageName in packages || it.category in categories) }
    .map { it.packageName }

  companion object {
    const val SHAPE = "match must be { packages: string[], categories: ('game' | 'social')[] }"

    private val CATEGORIES = mapOf(
      "game" to ApplicationInfo.CATEGORY_GAME,
      "social" to ApplicationInfo.CATEGORY_SOCIAL,
    )

    /** The JS object as a match, or null when it is malformed (an unknown category included). */
    fun parse(value: Map<String, Any?>): InstalledAppMatch? {
      val packages = strings(value["packages"]) ?: return null
      val categories = strings(value["categories"]) ?: return null
      return InstalledAppMatch(packages.toSet(), categories.mapTo(HashSet()) { CATEGORIES[it] ?: return null })
    }

    /** A list of strings; a missing one is empty, anything else is null. */
    fun strings(value: Any?): List<String>? {
      if (value == null) return emptyList()
      val list = ConfigValues.list(value) ?: return null
      return list.map { it as? String ?: return null }
    }
  }
}
