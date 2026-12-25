package expo.modules.screentime

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/** One finished calendar day: its date ("2026-12-24", the key it is stored under) and its bounds. */
internal data class UsageHistoryDay(val date: String, val window: ReportWindow)

/** An app whose use changed between the two halves of a [UsageComparison]. */
internal data class AppChange(
  val packageName: String,
  /** How much its use changed, always positive: the direction says which way. */
  val deltaMs: Long,
  /** Its use in the recent half. */
  val recentMs: Long,
)

/**
 * Two periods of the same number of full days, app by app. The twin of
 * `ReportAppChanges` (`targets/DeviceActivityReportExtension/ReportAppChanges.swift`),
 * rule for rule and with the same test cases.
 */
internal data class UsageComparison(
  val recentMs: Map<String, Long>,
  val earlierMs: Map<String, Long>,
  /** The names the apps had when their days were stored, for one uninstalled since. */
  val labels: Map<String, String> = emptyMap(),
) {
  /**
   * The apps used less ([down]) or more, by at least [minChangeMs] over the
   * whole period: the biggest change first, ties by package. An app of one
   * half only counts as zero in the other: both halves are whole.
   */
  fun changes(down: Boolean, minChangeMs: Long): List<AppChange> = (recentMs.keys + earlierMs.keys)
    .mapNotNull { packageName ->
      val recent = recentMs[packageName] ?: 0L
      val delta = recent - (earlierMs[packageName] ?: 0L)
      if (delta == 0L || (delta < 0) != down || abs(delta) < minChangeMs) null else AppChange(packageName, abs(delta), recent)
    }
    .sortedWith(compareByDescending<AppChange> { it.deltaMs }.thenBy { it.packageName })

  companion object {
    /** The least change that lists an app when the template says nothing: ten minutes. */
    const val DEFAULT_MIN_CHANGE_MS = 10 * 60_000L
    const val MAX_COMPARE_DAYS = 7
  }
}

/**
 * How long each app was used on each of the last [DAYS] finished days: what a
 * comparison of two weeks needs and Android does not keep (`UsageEvents` go
 * after about ten days). Pure; [UsageHistoryStore] fills and stores it.
 *
 * A day is stored whole or not at all. One whose beginning Android had already
 * forgotten is [gone]: it can never come back, so it is not looked for again,
 * and a comparison that needs it is not made.
 */
internal data class UsageHistory(
  /** By date, milliseconds per package. */
  val days: Map<String, Map<String, Long>> = emptyMap(),
  val labels: Map<String, String> = emptyMap(),
  val gone: Set<String> = emptySet(),
) {
  /** Which of the [finished] days are still to be read. */
  fun missing(finished: List<UsageHistoryDay>): List<UsageHistoryDay> = finished.filter { it.date !in days && it.date !in gone }

  /** Only the [finished] days, and only the names those need. */
  fun pruned(finished: List<UsageHistoryDay>): UsageHistory {
    val dates = finished.mapTo(HashSet()) { it.date }
    val kept = days.filterKeys { it in dates }
    val packages = kept.values.flatMapTo(HashSet()) { it.keys }
    return UsageHistory(kept, labels.filterKeys { it in packages }, gone.filterTo(LinkedHashSet()) { it in dates })
  }

  /** How many of the `2 * compareDays` days before today are stored. */
  fun stored(finished: List<UsageHistoryDay>, compareDays: Int): Int = finished.take(2 * compareDays).count { it.date in days }

  /**
   * The last [compareDays] days against as many before them, or null unless
   * every one of them is stored: a missing day read as zero would tell people
   * they used everything less. [counts] drops what is no app now (a launcher).
   */
  fun comparison(finished: List<UsageHistoryDay>, compareDays: Int, counts: (String) -> Boolean = { true }): UsageComparison? {
    val needed = 2 * compareDays
    if (compareDays < 1 || finished.size < needed || stored(finished, compareDays) < needed) return null
    fun sum(half: List<UsageHistoryDay>): Map<String, Long> {
      val total = HashMap<String, Long>()
      for (day in half) for ((packageName, ms) in days.getValue(day.date)) if (counts(packageName)) total[packageName] = (total[packageName] ?: 0L) + ms
      return total
    }
    return UsageComparison(sum(finished.subList(0, compareDays)), sum(finished.subList(compareDays, needed)), labels)
  }

  fun toJson(): JSONObject = JSONObject()
    .put(DAYS_KEY, JSONObject().also { all -> days.forEach { (date, apps) -> all.put(date, JSONObject().also { day -> apps.forEach { (name, ms) -> day.put(name, ms) } }) } })
    .put(LABELS_KEY, JSONObject().also { json -> labels.forEach { (name, label) -> json.put(name, label) } })
    .put(GONE_KEY, JSONArray(gone.sorted()))

  companion object {
    /** Two weeks: the longest comparison. */
    const val DAYS = 2 * UsageComparison.MAX_COMPARE_DAYS

    /** A day is read this long after it ended, so its last events are in the stream. */
    const val SETTLE_MS = 10_000L

    /**
     * How far before a day the stream is read to tell whether Android still
     * has all of it: a phone that was off for a weekend must not make the
     * day after look cut.
     */
    const val COVERAGE_MS = 3 * 24 * 3_600_000L

    /** Less than this in a day is not kept. */
    private const val MIN_DAY_MS = 1_000L

    private const val DAYS_KEY = "days"
    private const val LABELS_KEY = "labels"
    private const val GONE_KEY = "gone"

    /** The [count] finished days before the one [nowMs] is in, the latest first. */
    fun finishedDays(nowMs: Long, zone: TimeZone, count: Int = DAYS): List<UsageHistoryDay> {
      // Locale.US: the date is a key, so its calendar and digits are always the same.
      val calendar = Calendar.getInstance(zone, Locale.US)
      val result = ArrayList<UsageHistoryDay>(count)
      calendar.timeInMillis = ReportWindow.of(ReportWindow.DAILY, nowMs, zone, Locale.US).startMs
      repeat(count) {
        calendar.add(Calendar.DAY_OF_MONTH, -1)
        val date = String.format(Locale.US, "%04d-%02d-%02d", calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1, calendar.get(Calendar.DAY_OF_MONTH))
        result.add(UsageHistoryDay(date, ReportWindow.of(ReportWindow.DAILY, calendar.timeInMillis, zone, Locale.US)))
      }
      return result
    }

    /** What [Reader] found: the whole days, and those Android no longer has whole. */
    data class Reading(val days: Map<String, Map<String, Long>>, val gone: Set<String>)

    fun fromJson(json: JSONObject): UsageHistory {
      val days = LinkedHashMap<String, Map<String, Long>>()
      json.optJSONObject(DAYS_KEY)?.let { all ->
        for (date in all.keys()) {
          val day = all.optJSONObject(date) ?: continue
          days[date] = day.keys().asSequence().associateWith { day.optLong(it, 0L) }
        }
      }
      val labels = LinkedHashMap<String, String>()
      json.optJSONObject(LABELS_KEY)?.let { all -> for (name in all.keys()) (all.opt(name) as? String)?.let { labels[name] = it } }
      val gone = LinkedHashSet<String>()
      json.optJSONArray(GONE_KEY)?.let { array -> for (i in 0 until array.length()) (array.opt(i) as? String)?.let(gone::add) }
      return UsageHistory(days, labels, gone)
    }
  }

  /**
   * Reads several days from one pass over the event stream, which must start
   * [COVERAGE_MS] before the earliest of them. Each day is a report of its own
   * ([ReportAggregator]), so its numbers are the ones a daily report shows.
   */
  class Reader(days: List<UsageHistoryDay>, filter: ReportAppFilter) {
    private class Open(val day: UsageHistoryDay, val aggregator: ReportAggregator) {
      var closed = false
    }

    private val open = days.map { Open(it, ReportAggregator(it.window, filter)) }
    private var firstMs: Long? = null

    fun add(event: UsageEvent) {
      if (firstMs == null) firstMs = event.timestampMs
      for (entry in open) {
        if (entry.closed || event.timestampMs < entry.day.window.startMs - ReportAggregator.LOOKBACK_MS) continue
        // The first event after the day is read too: a phone that died with an
        // app open shows it there, and those hours are not use.
        entry.aggregator.add(event)
        if (event.timestampMs >= entry.day.window.endMs) entry.closed = true
      }
    }

    /**
     * Android drops its oldest events first, so a day is whole when something
     * from before it is still there. With no event at all nothing is known
     * (no access, a locked phone): neither stored nor gone.
     */
    fun result(): Reading {
      val first = firstMs ?: return Reading(emptyMap(), emptySet())
      val (whole, cut) = open.partition { first <= it.day.window.startMs }
      return Reading(
        whole.associate { entry ->
          entry.day.date to entry.aggregator.result(entry.day.window.endMs).topApps
            .filter { it.durationMs >= MIN_DAY_MS }
            .associate { it.packageName to it.durationMs }
        },
        cut.mapTo(LinkedHashSet()) { it.day.date },
      )
    }
  }
}

/**
 * The [UsageHistory] on disk: a document of its own beside the engine's (which
 * is rewritten far too often to carry two weeks of apps), under
 * `noBackupFilesDir`, so no backup of the system's takes it off the phone. The
 * library reads it to draw; JavaScript gets counts of days and nothing else.
 */
internal class UsageHistoryStore(private val context: Context) {
  private val store = StateStore(File(context.noBackupFilesDir, "expo_screen_time/usage"))

  /**
   * Stores the finished days that are missing. A read of a few hundred bytes
   * when none is. The whole pass runs inside the store's lock, so a [clear]
   * asked for meanwhile comes after it and wins.
   */
  fun record(nowMs: Long = System.currentTimeMillis(), zone: TimeZone = TimeZone.getDefault()) {
    val finished = UsageHistory.finishedDays(nowMs, zone)
    val source = ReportUsageSource(context)
    fun wanted(history: UsageHistory) =
      if (source.hasUsageAccess()) history.missing(finished).filter { nowMs >= it.window.endMs + UsageHistory.SETTLE_MS } else emptyList()

    val current = store.read(UsageHistory::fromJson)
    if (wanted(current).isEmpty() && current.pruned(finished) == current) return
    store.update { document ->
      val history = UsageHistory.fromJson(document)
      val missing = wanted(history)
      val reading = if (missing.isEmpty()) UsageHistory.Companion.Reading(emptyMap(), emptySet()) else source.days(missing, nowMs)
      val labels = HashMap(history.labels)
      for (packageName in reading.days.values.flatMapTo(HashSet()) { it.keys }) source.labels.labelOf(packageName)?.let { labels[packageName] = it }
      write(document, UsageHistory(history.days + reading.days, labels, history.gone + reading.gone).pruned(finished))
    }
  }

  /** How many days of a comparison are stored. */
  fun storedDays(compareDays: Int, nowMs: Long = System.currentTimeMillis(), zone: TimeZone = TimeZone.getDefault()): Int =
    store.read(UsageHistory::fromJson).stored(UsageHistory.finishedDays(nowMs, zone), compareDays)

  /** The comparison as of today, or null while a day of it is missing. */
  fun comparison(compareDays: Int, nowMs: Long = System.currentTimeMillis(), zone: TimeZone = TimeZone.getDefault()): UsageComparison? {
    val filter = ReportAppFilter(launchers = SystemExemptions.launchers(context), hostPackage = context.packageName)
    return store.read(UsageHistory::fromJson).comparison(UsageHistory.finishedDays(nowMs, zone), compareDays) { filter.counts(it, null) }
  }

  fun clear() = store.update { document -> document.keys().asSequence().toList().forEach(document::remove) }

  private fun write(document: JSONObject, history: UsageHistory) {
    val json = history.toJson()
    for (key in json.keys()) document.put(key, json.get(key))
  }
}
