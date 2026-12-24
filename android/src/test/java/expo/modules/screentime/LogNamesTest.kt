package expo.modules.screentime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A release build's log never names the apps a person blocks ([LogNames]). */
class LogNamesTest {
  @Test
  fun `a debuggable build names the app, any other hides it`() {
    assertEquals("com.example.app", LogNames.app("com.example.app", shown = true))
    assertEquals("hidden", LogNames.app("com.example.app", shown = false))
    assertEquals("[com.a, com.b]", LogNames.apps(listOf("com.a", "com.b"), shown = true))
    assertEquals("[2 hidden]", LogNames.apps(listOf("com.a", "com.b"), shown = false))
  }

  @Test
  fun `an exception's message, which can be a package name, is hidden with it`() {
    val e = IllegalStateException("com.example.app")
    assertEquals("IllegalStateException: com.example.app", LogNames.error(e, shown = true))
    assertEquals("IllegalStateException", LogNames.error(e, shown = false))
  }

  @Test
  fun `no log line writes a target, a package or a token directly`() {
    val raw = Regex("""Log\.[a-z]\(.*(\$(target|packageName|pkg|tag)\b|\$\{(activity\.target|it\.token|spent\.token|lifts\.apps|visibleNow|tracker\.resumed)\})""")
    val sources = File("src/main/java/expo/modules/screentime").listFiles { file -> file.extension == "kt" }!!
    assertTrue("the sources are read", sources.size > 40)
    assertEquals(emptyList<String>(), sources.flatMap { file -> file.readLines().filter(raw::containsMatchIn).map { "${file.name}: ${it.trim()}" } })
  }
}
