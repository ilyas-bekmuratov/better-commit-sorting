import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoiseClassifierTest {

    private class FakeFiles(private val files: Map<String, String>, private val dirs: Set<String> = emptySet()) : RepoFiles {
        override fun isFile(path: String) = path in files
        override fun isDirectory(path: String) = path in dirs || files.keys.any { it.startsWith("$path/") }
        override fun list(dir: String): List<String> {
            val prefix = if (dir.isEmpty()) "" else "$dir/"
            return (files.keys + dirs).filter { it.startsWith(prefix) && it.length > prefix.length }
                .map { it.substring(prefix.length).substringBefore('/') }.distinct()
        }
        override fun readText(path: String) = files[path]
    }

    private val rules = NoiseRules.loadDefault()

    private fun classify(
        path: String,
        removed: List<String> = emptyList(),
        added: List<String> = emptyList(),
        status: ChangeStatus = ChangeStatus.MODIFIED,
        files: RepoFiles = FakeFiles(emptyMap()),
        binary: Boolean = false,
    ) = NoiseClassifier(rules, files).classify(RepoChange(path, status), FileDiff(removed, added, binary))

    private fun assertVerdict(expected: Verdict, ruleId: String?, actual: Classification) {
        assertEquals(actual.reason, expected, actual.verdict)
        assertEquals(actual.reason, ruleId, actual.ruleId)
    }

    @Test
    fun `meta guid change is danger`() {
        val c = classify(
            "cpm2/Assets/UI/badge.png.meta",
            removed = listOf("guid: 0adefdbeae6f54772a520b6548d507ca"),
            added = listOf("guid: 1bcdefdbeae6f54772a520b6548d5000"),
        )
        assertVerdict(Verdict.DANGER, "meta-guid-changed", c)
    }

    @Test
    fun `cs meta guid change is danger too`() {
        val c = classify("Assets/Foo.cs.meta", listOf("guid: aaaa"), listOf("guid: bbbb"))
        assertVerdict(Verdict.DANGER, "meta-guid-changed", c)
    }

    @Test
    fun `material that only gains shader texture slots is noise`() {
        val c = classify(
            "cpm2/Assets/Cars/Body.mat",
            added = listOf(
                "    - _AutomotiveRainNormal:",
                "        m_Texture: {fileID: 0}",
                "        m_Scale: {x: 1, y: 1}",
                "        m_Offset: {x: 0, y: 0}",
                "    - _AutomotiveRainStrength: 0.5",
            ),
        )
        assertVerdict(Verdict.NOISE, "material-shader-properties", c)
    }

    @Test
    fun `material with reordered properties is noise`() {
        val c = classify(
            "Assets/Body.mat",
            removed = listOf("    - _Glossiness: 0.5", "    - _Metallic: 0"),
            added = listOf("    - _Metallic: 0", "    - _Glossiness: 0.5"),
        )
        assertVerdict(Verdict.NOISE, "material-shader-properties", c)
    }

    @Test
    fun `material value change is real work`() {
        val c = classify("Assets/Body.mat", removed = listOf("    - _Glossiness: 0.5"), added = listOf("    - _Glossiness: 0.8"))
        assertVerdict(Verdict.REAL, null, c)
        assertTrue(c.reason, c.reason.contains("material-shader-properties"))
    }

    @Test
    fun `material with assigned texture is real work`() {
        val c = classify(
            "Assets/Body.mat",
            added = listOf("    - _Decal:", "        m_Texture: {fileID: 2800000, guid: 01d39c24420ad3047b0e8568ee2c112f, type: 3}"),
        )
        assertVerdict(Verdict.REAL, null, c)
    }

    @Test
    fun `prefab antialiasing and default fields are noise`() {
        val c = classify(
            "cpm2/Assets/Cars/Car01.prefab",
            removed = listOf("  m_Antialiasing: 0"),
            added = listOf("  m_Antialiasing: 2", "  m_NewToggle: 0", "  m_Target: {fileID: 0}"),
        )
        assertVerdict(Verdict.NOISE, "prefab-reserialized", c)
    }

    @Test
    fun `prefab with same lines in different order is noise`() {
        val c = classify(
            "Assets/Car.prefab",
            removed = listOf("  - {fileID: 111}", "  - {fileID: 222}"),
            added = listOf("  - {fileID: 222}", "  - {fileID: 111}"),
        )
        assertVerdict(Verdict.NOISE, "prefab-reserialized", c)
    }

    @Test
    fun `prefab with a new game object is real work`() {
        val c = classify(
            "cpm2/Assets/UI/ComboBlitzHudWindow.prefab",
            added = listOf(
                "  - {fileID: 7872435172610469550}",
                "--- !u!1 &2517400391038116777",
                "GameObject:",
                "  m_ObjectHideFlags: 0",
                "  m_Name: InputHintsSpawner",
            ),
        )
        assertVerdict(Verdict.REAL, null, c)
    }

    @Test
    fun `prefab value set to zero is real work`() {
        val c = classify("Assets/Car.prefab", removed = listOf("  m_Speed: 5"), added = listOf("  m_Speed: 0"))
        assertVerdict(Verdict.REAL, null, c)
    }

    @Test
    fun `tmp font atlas growth is noise`() {
        val c = classify(
            "cpm2/Assets/UI/Fonts/17235 SDF.asset",
            removed = listOf("  m_AtlasWidth: 512"),
            added = listOf(
                "  - m_Index: 812",
                "    m_Metrics:",
                "      m_Width: 30",
                "      m_HorizontalBearingX: 1.5",
                "    m_GlyphRect:",
                "      m_X: 10",
                "    m_Scale: 1",
                "    m_AtlasIndex: 0",
                "  m_AtlasWidth: 1024",
                "  - m_ElementType: 1",
                "    m_Unicode: 1081",
                "    m_GlyphIndex: 812",
            ),
        )
        assertVerdict(Verdict.NOISE, "tmp-dynamic-atlas", c)
    }

    @Test
    fun `tmp font fallback table change is real work`() {
        val c = classify(
            "Assets/Fonts/Main Fallback.asset",
            added = listOf("  m_FallbackFontAssetTable:", "  - {fileID: 11400000, guid: 0f0d3cbc34784d2e894f08911818278f, type: 2}"),
        )
        assertVerdict(Verdict.REAL, null, c)
    }

    @Test
    fun `texture meta importer change is noise`() {
        val c = classify("Assets/UI/icon.PNG.meta", listOf("  maxTextureSize: 2048"), listOf("  maxTextureSize: 1024"))
        assertVerdict(Verdict.NOISE, "fbx-texture-importer", c)
    }

    @Test
    fun `fbx meta importer change is noise`() {
        val c = classify("Assets/Models/desert.FBX.meta", listOf("    materialLocation: 1"), listOf("    materialLocation: 0"))
        assertVerdict(Verdict.NOISE, "fbx-texture-importer", c)
    }

    @Test
    fun `editor build settings rewrap is noise`() {
        val c = classify(
            "cpm2/ProjectSettings/EditorBuildSettings.asset",
            removed = listOf("  m_configObjects: {com.unity.input.settings: {fileID: 11400000, guid: abc,", "      type: 2}}"),
            added = listOf("  m_configObjects: {com.unity.input.settings: {fileID: 11400000,", "      guid: abc, type: 2}}"),
        )
        assertVerdict(Verdict.NOISE, "editor-build-settings-rewrap", c)
    }

    @Test
    fun `editor build settings scene toggle is real work`() {
        val c = classify("cpm2/ProjectSettings/EditorBuildSettings.asset", listOf("  - enabled: 1"), listOf("  - enabled: 0"))
        assertVerdict(Verdict.REAL, null, c)
    }

    @Test
    fun `wwise bank platform and guid swap is noise`() {
        val c = classify(
            "cpm2/Assets/WwiseData/Banks/Amb_City.asset",
            removed = listOf("  - WwisePlatform: Android", "    - m_AssetGUID: ff3f4dad602ad1b4ead9cb6e6be3438e"),
            added = listOf("  - WwisePlatform: Windows", "    - m_AssetGUID: 0e3f4dad602ad1b4ead9cb6e6be34300"),
        )
        assertVerdict(Verdict.NOISE, "wwise-bank-platform-swap", c)
    }

    @Test
    fun `wwise bank with new localized key is real work`() {
        val c = classify("cpm2/Assets/WwiseData/Banks/Amb_City.asset", added = listOf("    - Voice"))
        assertVerdict(Verdict.REAL, null, c)
    }

    @Test
    fun `render texture with line ending only diff is noise`() {
        assertVerdict(Verdict.NOISE, "whitespace-only-assets", classify("Assets/RT/Minimap.renderTexture"))
        assertVerdict(Verdict.NOISE, "whitespace-only-assets", classify("Assets/Tools/PWBData.txt", listOf("a b"), listOf("a  b")))
    }

    @Test
    fun `ftGlobalStorage with new content is real work`() {
        val c = classify(
            "cpm2/Assets/Levels/Materials/ftGlobalStorage.asset",
            added = listOf("  - Assets/_OldScenes/Mountains/Models/Hot_Spring.fbx"),
        )
        assertVerdict(Verdict.REAL, null, c)
    }

    @Test
    fun `code, scenes and unmatched files are real work`() {
        assertVerdict(Verdict.REAL, "code", classify("Assets/Scripts/Foo.cs", listOf("a"), listOf("b")))
        assertVerdict(Verdict.REAL, "code", classify("Assets/Input/Game.inputactions", listOf("a"), listOf("b")))
        assertVerdict(Verdict.REAL, "code", classify("Assets/Game.Core.asmdef", listOf("a"), listOf("b")))
        assertVerdict(Verdict.REAL, "code", classify("Assets/Scenes/0 menu.unity", listOf("a"), listOf("b")))
        assertVerdict(Verdict.REAL, null, classify("Assets/Data/Settings.asset", listOf("a"), listOf("b")))
        assertVerdict(Verdict.REAL, null, classify("Assets/Data/Deleted.mat", status = ChangeStatus.DELETED))
    }

    @Test
    fun `conflicts are never noise`() {
        assertVerdict(Verdict.REAL, null, classify("Assets/Car.prefab", status = ChangeStatus.CONFLICT))
    }

    @Test
    fun `binary diff is not classified by content`() {
        assertVerdict(Verdict.REAL, null, classify("Assets/Car.prefab", binary = true))
    }

    @Test
    fun `untracked files in fbm folder next to fbx are noise`() {
        val files = FakeFiles(mapOf("Scenes/GPS/desert.FBX" to "", "Scenes/GPS/desert.FBX.meta" to "", "Scenes/GPS/desert.fbm/road.png" to ""))
        assertVerdict(Verdict.NOISE, "fbm-extract", classify("Scenes/GPS/desert.fbm/road.png", status = ChangeStatus.UNTRACKED, files = files))
        assertVerdict(Verdict.NOISE, "fbm-extract", classify("Scenes/GPS/desert.fbm/road.png.meta", status = ChangeStatus.UNTRACKED, files = files))
        assertVerdict(Verdict.NOISE, "fbm-extract", classify("Scenes/GPS/desert.fbm.meta", status = ChangeStatus.UNTRACKED, files = files))
    }

    @Test
    fun `fbm folder without matching fbx is real work`() {
        val files = FakeFiles(mapOf("Scenes/GPS/other.fbx" to "", "Scenes/GPS/desert.fbm/road.png" to ""))
        assertVerdict(Verdict.REAL, null, classify("Scenes/GPS/desert.fbm/road.png", status = ChangeStatus.UNTRACKED, files = files))
    }

    @Test
    fun `untracked material extracted by legacy fbx is noise`() {
        val files = FakeFiles(
            mapOf(
                "GPS/desert.FBX" to "",
                "GPS/desert.FBX.meta" to "ModelImporter:\n  materials:\n    materialImportMode: 1\n    materialLocation: 0\n",
                "GPS/Materials/tunnel.mat" to "",
            )
        )
        assertVerdict(Verdict.NOISE, "legacy-fbx-material", classify("GPS/Materials/tunnel.mat", status = ChangeStatus.UNTRACKED, files = files))
        assertVerdict(Verdict.NOISE, "legacy-fbx-material", classify("GPS/Materials/tunnel.mat.meta", status = ChangeStatus.UNTRACKED, files = files))
    }

    @Test
    fun `untracked material next to modern fbx is real work`() {
        val files = FakeFiles(
            mapOf("GPS/desert.fbx.meta" to "    materialLocation: 1\n", "GPS/desert.fbx" to "", "GPS/Materials/tunnel.mat" to "")
        )
        assertVerdict(Verdict.REAL, null, classify("GPS/Materials/tunnel.mat", status = ChangeStatus.UNTRACKED, files = files))
    }

    @Test
    fun `tracked material change in legacy folder still needs content check`() {
        val c = classify("GPS/Materials/tunnel.mat", listOf("    - _Glossiness: 0.5"), listOf("    - _Glossiness: 0.9"))
        assertVerdict(Verdict.REAL, null, c)
    }

    @Test
    fun `meta of empty folder is noise`() {
        val files = FakeFiles(emptyMap(), dirs = setOf("Assets/Empty"))
        assertVerdict(Verdict.NOISE, "empty-folder-meta", classify("Assets/Empty.meta", status = ChangeStatus.UNTRACKED, files = files))
        assertVerdict(Verdict.NOISE, "empty-folder-meta", classify("Assets/Empty.meta", status = ChangeStatus.ADDED, files = files))
    }

    @Test
    fun `meta of non-empty folder is real work`() {
        val files = FakeFiles(mapOf("Assets/Full/a.cs" to ""))
        assertVerdict(Verdict.REAL, null, classify("Assets/Full.meta", status = ChangeStatus.UNTRACKED, files = files))
    }

    @Test
    fun `custom rules file can add a new noise kind`() {
        val custom = NoiseRules.parse(
            """{"rules":[{"id":"lighting","paths":["**/*.lighting"],"allowed":["^\\s*m_BakeBackend: \\d+$"]}]}"""
        )
        val c = NoiseClassifier(custom, FakeFiles(emptyMap()))
            .classify(RepoChange("Assets/Main.lighting", ChangeStatus.MODIFIED), FileDiff(listOf("  m_BakeBackend: 0"), listOf("  m_BakeBackend: 1")))
        assertVerdict(Verdict.NOISE, "lighting", c)
    }

    @Test(expected = RuleParseException::class)
    fun `bad regex in rules file is reported`() {
        NoiseRules.parse("""{"rules":[{"id":"x","paths":["**"],"allowed":["("]}]}""")
    }

    @Test
    fun `glob matching`() {
        assertTrue(NoiseRules.globToRegex("**/*.mat").matches("a/b/c.MAT"))
        assertTrue(NoiseRules.globToRegex("**/*.mat").matches("c.mat"))
        assertTrue(!NoiseRules.globToRegex("**/*.mat").matches("c.mat.meta"))
        assertTrue(NoiseRules.globToRegex("**/Fonts/**/*.asset").matches("x/Fonts/a.asset"))
        assertTrue(NoiseRules.globToRegex("**/*.{png,fbx}.meta").matches("x/y.FBX.meta"))
        assertTrue(NoiseRules.globToRegex("**/*.fbm/**").matches("x/desert.fbm/a/b.png"))
    }
}
