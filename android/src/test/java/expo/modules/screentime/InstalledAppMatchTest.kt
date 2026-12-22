package expo.modules.screentime

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Which installed apps `addInstalledApps` picks: the caller's list, the declared categories, never an exempt app. */
class InstalledAppMatchTest {
  private val photos = InstalledApp("com.example.photos", ApplicationInfo.CATEGORY_SOCIAL)
  private val chess = InstalledApp("com.example.chess", ApplicationInfo.CATEGORY_GAME)
  private val bets = InstalledApp("com.example.bets", ApplicationInfo.CATEGORY_UNDEFINED)
  private val notes = InstalledApp("com.example.notes", ApplicationInfo.CATEGORY_PRODUCTIVITY)
  private val apps = listOf(photos, chess, bets, notes)

  private fun match(packages: List<String> = emptyList(), categories: List<String> = emptyList()) =
    requireNotNull(InstalledAppMatch.parse(mapOf("packages" to packages, "categories" to categories)))

  @Test
  fun `the list picks apps whatever they declare`() {
    assertEquals(listOf("com.example.bets"), match(packages = listOf("com.example.bets", "com.example.absent")).select(apps, emptySet()))
  }

  @Test
  fun `a category picks the apps that declare it`() {
    assertEquals(listOf("com.example.chess"), match(categories = listOf("game")).select(apps, emptySet()))
    assertEquals(listOf("com.example.photos"), match(categories = listOf("social")).select(apps, emptySet()))
  }

  @Test
  fun `the list and the categories add up, each app once and in order`() {
    val both = match(packages = listOf("com.example.bets", "com.example.photos"), categories = listOf("social", "game"))
    assertEquals(listOf("com.example.photos", "com.example.chess", "com.example.bets"), both.select(apps, emptySet()))
  }

  @Test
  fun `an app the engine never shields is left out, listed or not`() {
    val match = match(packages = listOf("com.example.bets"), categories = listOf("game"))
    assertEquals(listOf("com.example.bets"), match.select(apps, setOf("com.example.chess")))
    assertEquals(listOf("com.example.chess"), match.select(apps, setOf("com.example.bets")))
  }

  @Test
  fun `an empty match picks nothing, not the apps that declare nothing`() {
    assertEquals(emptyList<String>(), match().select(apps, emptySet()))
    assertEquals(emptyList<String>(), requireNotNull(InstalledAppMatch.parse(emptyMap())).select(apps, emptySet()))
  }

  @Test
  fun `a package name matches whole, never by its start`() {
    assertEquals(emptyList<String>(), match(packages = listOf("com.example", "com.example.bet")).select(apps, emptySet()))
  }

  @Test
  fun `a malformed match is refused`() {
    assertNull(InstalledAppMatch.parse(mapOf("packages" to "com.example.bets")))
    assertNull(InstalledAppMatch.parse(mapOf("packages" to listOf(1.0))))
    assertNull(InstalledAppMatch.parse(mapOf("categories" to listOf("gambling"))))
    assertNotNull(InstalledAppMatch.parse(mapOf("packages" to null)))
  }
}
