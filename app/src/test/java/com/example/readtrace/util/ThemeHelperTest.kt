package com.example.readtrace.util

import android.app.Application
import com.example.readtrace.data.UserPreferencesManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemeHelperTest {

    private val requiredAttrNames = listOf(
        "rtBackground",
        "rtGlass",
        "rtInk",
        "rtMuted",
        "rtAccent",
        "rtAccentText",
        "rtOnAccent",
        "rtGoldAccent",
        "rtGoldText",
        "rtDivider",
    )

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(File(relativePath), File("app/$relativePath"), File("../$relativePath"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Cannot locate $relativePath from cwd=${File(".").absolutePath}")
    }

    private fun parseStyleItems(xmlFile: File, styleName: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xmlFile)
        val styles = doc.getElementsByTagName("style")
        for (i in 0 until styles.length) {
            val styleNode = styles.item(i)
            val attrs = styleNode.attributes ?: continue
            if (attrs.getNamedItem("name")?.nodeValue != styleName) continue
            val map = mutableMapOf<String, String>()
            val children = styleNode.childNodes
            for (j in 0 until children.length) {
                val child = children.item(j)
                if (child.nodeName == "item") {
                    val itemName = child.attributes?.getNamedItem("name")?.nodeValue ?: continue
                    map[itemName] = child.textContent.orEmpty().trim()
                }
            }
            return map
        }
        error("Style '$styleName' not found in ${xmlFile.path}")
    }

    @Test
    fun `all four theme ids map to distinct enum entries`() {
        assertEquals(4, AppThemeStyle.entries.size)
        assertEquals(AppThemeStyle.MIST_BLUE, AppThemeStyle.fromId(1))
        assertEquals(AppThemeStyle.MOSS, AppThemeStyle.fromId(2))
        assertEquals(AppThemeStyle.INK_PAPER, AppThemeStyle.fromId(3))
        assertEquals(AppThemeStyle.PRUSSIAN, AppThemeStyle.fromId(4))
        assertEquals(AppThemeStyle.entries.size, AppThemeStyle.entries.map { it.id }.toSet().size)
    }

    @Test
    fun `unknown theme ids safely fall back to MIST_BLUE`() {
        assertEquals(AppThemeStyle.MIST_BLUE, AppThemeStyle.fromId(0))
        assertEquals(AppThemeStyle.MIST_BLUE, AppThemeStyle.fromId(-1))
        assertEquals(AppThemeStyle.MIST_BLUE, AppThemeStyle.fromId(99))
    }

    @Test
    fun `prussian theme slot displays warmed stone tea-gray name`() {
        assertEquals(4, AppThemeStyle.PRUSSIAN.id)
        assertEquals("雾石", AppThemeStyle.PRUSSIAN.shortName)
        assertEquals("4 · 雾石茶灰", AppThemeStyle.PRUSSIAN.displayName)
    }

    @Test
    fun `all themes declare every required rt attribute in day configuration`() {
        val baseItems = parseStyleItems(resolveProjectFile("src/main/res/values/themes.xml"), "Base.Theme.Readtrace")
        val overlayFile = resolveProjectFile("src/main/res/values/styles_themes.xml")
        val overlays = listOf(
            "MIST_BLUE" to null,
            "MOSS" to "ThemeOverlay.ReadTrace.Moss",
            "INK_PAPER" to "ThemeOverlay.ReadTrace.InkPaper",
            "PRUSSIAN" to "ThemeOverlay.ReadTrace.Prussian",
        )
        overlays.forEach { (name, styleName) ->
            val effective = if (styleName == null) baseItems else baseItems + parseStyleItems(overlayFile, styleName)
            requiredAttrNames.forEach { attr ->
                val value = effective[attr]
                assertTrue("Day theme $name missing or blank attr $attr", !value.isNullOrBlank())
            }
        }
    }

    @Test
    fun `all themes declare every required rt attribute in night configuration`() {
        val baseItems = parseStyleItems(resolveProjectFile("src/main/res/values-night/themes.xml"), "Base.Theme.Readtrace")
        val overlayFile = resolveProjectFile("src/main/res/values-night/styles_themes.xml")
        val overlays = listOf(
            "MIST_BLUE" to null,
            "MOSS" to "ThemeOverlay.ReadTrace.Moss",
            "INK_PAPER" to "ThemeOverlay.ReadTrace.InkPaper",
            "PRUSSIAN" to "ThemeOverlay.ReadTrace.Prussian",
        )
        overlays.forEach { (name, styleName) ->
            val effective = if (styleName == null) baseItems else baseItems + parseStyleItems(overlayFile, styleName)
            requiredAttrNames.forEach { attr ->
                val value = effective[attr]
                assertTrue("Night theme $name missing or blank attr $attr", !value.isNullOrBlank())
            }
        }
    }

    @Test
    fun `getThemeStyle reads persisted theme id from preferences`() {
        val app = RuntimeEnvironment.getApplication()
        UserPreferencesManager.setThemeStyleId(app, AppThemeStyle.PRUSSIAN.id)
        assertEquals(AppThemeStyle.PRUSSIAN, ThemeHelper.getThemeStyle(app))
        UserPreferencesManager.setThemeStyleId(app, 999)
        assertEquals(AppThemeStyle.MIST_BLUE, ThemeHelper.getThemeStyle(app))
        assertTrue(AppThemeStyle.MIST_BLUE.overlayResId == 0)
    }
}
