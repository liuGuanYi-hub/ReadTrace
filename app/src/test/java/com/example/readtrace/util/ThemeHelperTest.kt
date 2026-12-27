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
        "rtCardRadius",
        "rtCardFeaturedRadius",
        "rtCardStrokeWidth",
        "rtInputRadius",
        "rtButtonRadius",
        "rtChipRadius",
        "rtCoverRadius",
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
    fun `all six macro theme ids map to distinct entries and geometry`() {
        assertEquals(6, AppThemeStyle.entries.size)
        assertEquals(AppThemeStyle.MIST_BLUE, AppThemeStyle.fromId(1))
        assertEquals(AppThemeStyle.MOSS, AppThemeStyle.fromId(2))
        assertEquals(AppThemeStyle.INK_PAPER, AppThemeStyle.fromId(3))
        assertEquals(AppThemeStyle.PRUSSIAN, AppThemeStyle.fromId(4))
        assertEquals(AppThemeStyle.TERMINAL, AppThemeStyle.fromId(5))
        assertEquals(AppThemeStyle.AURORA, AppThemeStyle.fromId(6))
        assertEquals(AppThemeStyle.entries.size, AppThemeStyle.entries.map { it.id }.toSet().size)
        assertEquals(AppThemeStyle.entries.size, AppThemeStyle.entries.map { it.previewCornerDp }.toSet().size)
    }

    @Test
    fun `unknown theme ids safely fall back to MIST_BLUE`() {
        assertEquals(AppThemeStyle.MIST_BLUE, AppThemeStyle.fromId(0))
        assertEquals(AppThemeStyle.MIST_BLUE, AppThemeStyle.fromId(-1))
        assertEquals(AppThemeStyle.MIST_BLUE, AppThemeStyle.fromId(99))
    }

    @Test
    fun `macro theme slots expose distinct persona display names`() {
        assertEquals("素墨", AppThemeStyle.MIST_BLUE.shortName)
        assertEquals("1 · 素墨画刊", AppThemeStyle.MIST_BLUE.displayName)
        assertEquals("手帐", AppThemeStyle.MOSS.shortName)
        assertEquals("报刊", AppThemeStyle.INK_PAPER.shortName)
        assertEquals("胶片", AppThemeStyle.PRUSSIAN.shortName)
        assertEquals("终端", AppThemeStyle.TERMINAL.shortName)
        assertEquals("极光", AppThemeStyle.AURORA.shortName)
    }

    @Test
    fun `cloud sync payload preserves all six theme ids without clamping`() {
        val original = com.example.readtrace.sync.CloudSyncModels.SyncedUserSettings(
            themeStyleId = AppThemeStyle.AURORA.id,
        )
        val json = com.example.readtrace.sync.CloudSyncModels.userSettingsPayloadJson(original)
        val restored = com.example.readtrace.sync.CloudSyncModels.userSettingsFromPayload(json)
        assertEquals(AppThemeStyle.entries.size, restored.themeStyleId)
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
            "TERMINAL" to "ThemeOverlay.ReadTrace.Terminal",
            "AURORA" to "ThemeOverlay.ReadTrace.Aurora",
        )
        val cardRadii = mutableSetOf<String>()
        overlays.forEach { (name, styleName) ->
            val effective = if (styleName == null) baseItems else baseItems + parseStyleItems(overlayFile, styleName)
            requiredAttrNames.forEach { attr ->
                val value = effective[attr]
                assertTrue("Day theme $name missing or blank attr $attr", !value.isNullOrBlank())
            }
            cardRadii += effective.getValue("rtCardRadius")
        }
        assertEquals("Every macro theme should have a distinct rtCardRadius", 6, cardRadii.size)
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
            "TERMINAL" to "ThemeOverlay.ReadTrace.Terminal",
            "AURORA" to "ThemeOverlay.ReadTrace.Aurora",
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
