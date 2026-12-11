import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitParsingTest {

    @Test
    fun `status -z parses all change kinds`() {
        val out = " M a b/c.mat\u0000?? new.png\u0000A  added.cs\u0000 D gone.mat\u0000UU conflict.prefab\u0000R  to.cs\u0000from.cs\u0000"
        assertEquals(
            listOf(
                RepoChange("a b/c.mat", ChangeStatus.MODIFIED),
                RepoChange("new.png", ChangeStatus.UNTRACKED),
                RepoChange("added.cs", ChangeStatus.ADDED),
                RepoChange("gone.mat", ChangeStatus.DELETED),
                RepoChange("conflict.prefab", ChangeStatus.CONFLICT),
                RepoChange("to.cs", ChangeStatus.ADDED),
                RepoChange("from.cs", ChangeStatus.DELETED),
            ),
            GitParsing.parseStatusZ(out),
        )
    }

    @Test
    fun `diff -U0 parses paths with spaces, hunks and binary files`() {
        val out = """
            diff --git a/cpm2/Assets/_Car Parking/Body.mat b/cpm2/Assets/_Car Parking/Body.mat
            index 599892b..ac5ffc6 100644
            --- a/cpm2/Assets/_Car Parking/Body.mat
            +++ b/cpm2/Assets/_Car Parking/Body.mat
            @@ -191 +191,2 @@ Material:
            -    - _A: 1
            +    - _A: 1
            +--- !u!1 &123
            diff --git a/img.png b/img.png
            index 1..2 100644
            Binary files a/img.png and b/img.png differ
            diff --git "a/caf\303\251.mat" "b/caf\303\251.mat"
            --- "a/caf\303\251.mat"
            +++ "b/caf\303\251.mat"
            @@ -1 +1 @@
            -x
            +y
        """.trimIndent().replace("\n", "\r\n")
        val diffs = GitParsing.parseDiff(out)
        val mat = diffs.getValue("cpm2/Assets/_Car Parking/Body.mat")
        assertEquals(listOf("    - _A: 1"), mat.removed)
        assertEquals(listOf("    - _A: 1", "--- !u!1 &123"), mat.added)
        assertTrue(diffs.getValue("img.png").binary)
        assertEquals(listOf("y"), diffs.getValue("café.mat").added)
    }

    @Test
    fun `ls-files -v keeps only flagged files`() {
        val flags = GitParsing.parseLsFilesV("H normal.cs\u0000S cpm2/UserSettings/Layouts/default-2022.dwlt\u0000h assumed.txt\u0000s both.txt\u0000")
        assertEquals(
            listOf(
                IndexFlags("cpm2/UserSettings/Layouts/default-2022.dwlt", skipWorktree = true, assumeUnchanged = false),
                IndexFlags("assumed.txt", skipWorktree = false, assumeUnchanged = true),
                IndexFlags("both.txt", skipWorktree = true, assumeUnchanged = true),
            ),
            flags,
        )
    }

    @Test
    fun `check-ignore -v -z parses matches`() {
        val out = "cpm2/.gitignore\u000012\u0000/[Uu]ser[Ss]ettings/\u0000cpm2/UserSettings/Layouts/a.dwlt\u0000"
        assertEquals(
            listOf(IgnoreMatch("cpm2/UserSettings/Layouts/a.dwlt", "cpm2/.gitignore", 12, "/[Uu]ser[Ss]ettings/")),
            GitParsing.parseCheckIgnoreVZ(out),
        )
    }

    @Test
    fun `reorder cancellation keeps only unmatched lines`() {
        val (removed, added) = NoiseClassifier.cancelReordered(listOf("a", "b", "b", "c"), listOf("b", "a", "d"))
        assertEquals(listOf("b", "c"), removed)
        assertEquals(listOf("d"), added)
    }

    @Test
    fun `ignore file edits`() {
        val content = "# comment\r\n/Library/\r\n\r\n*.tmp\r\n"
        val entries = IgnoreFiles.entries(content)
        assertEquals(listOf(IgnoreEntry(2, "/Library/"), IgnoreEntry(4, "*.tmp")), entries)
        assertEquals("# comment\r\n/Library/\r\n\r\n*.tmp\r\n/x\r\n", IgnoreFiles.append(content, "/x"))
        assertEquals("a\n/x\n", IgnoreFiles.append("a", "/x"))
        assertEquals("# comment\r\n\r\n*.tmp\r\n", IgnoreFiles.removeLines(content, listOf(IgnoreEntry(2, "/Library/"))))
        assertEquals(content, IgnoreFiles.removeLines(content, listOf(IgnoreEntry(2, "changed since read"))))
    }

    @Test
    fun `patterns for paths are anchored, escaped and relative to the ignore file`() {
        assertEquals("/cpm2/Assets/GPS/desert.fbm/", IgnoreFiles.patternFor("cpm2/Assets/GPS/desert.fbm/", ""))
        assertEquals("/Assets/a\\[1].mat", IgnoreFiles.patternFor("cpm2/Assets/a[1].mat", "cpm2"))
        assertEquals("/\\#notes.txt", IgnoreFiles.patternFor("#notes.txt", ""))
        assertEquals("/trail\\ ", IgnoreFiles.patternFor("trail ", ""))
        assertNull(IgnoreFiles.patternFor("other/a.txt", "cpm2"))
    }
}
