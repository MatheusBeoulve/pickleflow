import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.concurrent.TimeUnit

class VerifyNewCodeCoverageTaskTest {

    @Test
    fun `reads the added and changed lines of each file a diff names`() {
        val diff = """
            diff --git a/m/src/main/java/a/A.java b/m/src/main/java/a/A.java
            --- a/m/src/main/java/a/A.java
            +++ b/m/src/main/java/a/A.java
            @@ -3 +3 @@ class A {
            -old
            +new
            @@ -10,0 +11,3 @@ class A {
            +one
            +two
            +three
            @@ -20,2 +23,0 @@ class A {
            -gone
            -gone
            diff --git a/m/src/main/java/a/B.java b/m/src/main/java/a/B.java
            new file mode 100644
            --- /dev/null
            +++ b/m/src/main/java/a/B.java
            @@ -0,0 +1,2 @@
            +class B {
            +}
            diff --git a/m/src/main/java/a/C.java b/m/src/main/java/a/C.java
            --- a/m/src/main/java/a/C.java
            +++ b/m/src/main/java/a/C.java
            @@ -5,2 +4,0 @@
            -removed
            -removed
        """.trimIndent()

        assertEquals(
            mapOf("m/src/main/java/a/A.java" to setOf(3, 11, 12, 13), "m/src/main/java/a/B.java" to setOf(1, 2)),
            NewCodeCoverage.parseDiff(diff)
        )
    }

    @Test
    fun `merges the reports so a line ran when any test run ran it`(@TempDir dir: Path) {
        val unit = report(dir.resolve("unit.xml").toFile(), "a/b", "A.java", mapOf(1 to false, 2 to true, 3 to false))
        val integration = report(dir.resolve("it.xml").toFile(), "a/b", "A.java", mapOf(1 to true, 3 to false))

        assertEquals(
            mapOf("a/b/A.java" to mapOf(1 to true, 2 to true, 3 to false)),
            NewCodeCoverage.readReports(listOf(unit, integration))
        )
    }

    @Test
    fun `counts only changed lines with code in files under the measured source roots`(@TempDir dir: Path) {
        val root = dir.toFile()
        val sources = File(root, "m/src/main/java").apply { mkdirs() }
        val result = NewCodeCoverage.measure(
            root.canonicalFile,
            listOf(sources.canonicalFile),
            mapOf(
                "m/src/main/java/a/A.java" to setOf(1, 2, 3, 4, 5),
                "m/src/test/java/a/ATest.java" to setOf(1, 2),
                "m/src/main/java/a/package-info.java" to setOf(1)
            ),
            mapOf(
                "a/A.java" to mapOf(2 to true, 3 to false, 4 to false, 9 to false),
                "a/ATest.java" to mapOf(1 to false)
            )
        )

        assertEquals(listOf(NewCodeCoverage.FileResult("m/src/main/java/a/A.java", 1, 3, listOf(3, 4))), result.files)
        assertEquals(1.0 / 3, result.ratio, 1e-9)
        assertTrue(result.describe("abc", 0.8).contains("not run: 3-4"))
    }

    @Test
    fun `writes uncovered lines as ranges`() {
        assertEquals("3, 7-9, 12", NewCodeCoverage.ranges(listOf(3, 7, 8, 9, 12)))
        assertEquals("5", NewCodeCoverage.ranges(listOf(5)))
    }

    @Test
    fun `passes and fails on the lines changed since the base, committed or not, and new files`(@TempDir dir: Path) {
        val repo = dir.toFile()
        git(repo, "init", "-q", "-b", "main")
        git(repo, "config", "user.email", "test@example.com")
        git(repo, "config", "user.name", "Test")
        val sources = File(repo, "m/src/main/java/a").apply { mkdirs() }
        File(sources, "A.java").writeText((1..10).joinToString("\n") { "line $it" } + "\n")
        git(repo, "add", ".")
        git(repo, "commit", "-q", "-m", "base")
        val base = git(repo, "rev-parse", "HEAD").trim()

        // a committed change on line 2, an uncommitted one on line 5, and a file git does not track yet
        File(sources, "A.java").writeText((1..10).joinToString("\n") { if (it == 2) "changed" else "line $it" } + "\n")
        git(repo, "commit", "-q", "-am", "change")
        File(sources, "A.java").writeText((1..10).joinToString("\n") {
            if (it == 2) "changed" else if (it == 5) "edited" else "line $it"
        } + "\n")
        File(sources, "B.java").writeText("one\ntwo\n")

        val covered = report(File(repo, "covered.xml"), "a", "A.java", mapOf(2 to true, 5 to true, 7 to false))
        report(File(repo, "b.xml"), "a", "B.java", mapOf(1 to true, 2 to true))
        val task = task(repo, base, listOf(covered, File(repo, "b.xml")))
        task.verify()
        assertTrue(task.reportFile.get().asFile.readText().startsWith("New code coverage: 100.0% of 4 changed lines"))

        val missed = report(File(repo, "missed.xml"), "a", "A.java", mapOf(2 to true, 5 to false))
        val failure = assertThrows(GradleException::class.java) {
            task(repo, base, listOf(missed, File(repo, "b.xml"))).verify()
        }
        assertTrue(failure.message!!.contains("75.0% of 4 changed lines (minimum 80.0%)"), failure.message)
        assertTrue(failure.message!!.contains("not run: 5"), failure.message)
    }

    @Test
    fun `asks for a base when the branch has none to measure from`(@TempDir dir: Path) {
        val repo = dir.toFile()
        git(repo, "init", "-q", "-b", "main")
        git(repo, "config", "user.email", "test@example.com")
        git(repo, "config", "user.name", "Test")
        File(repo, "README").writeText("x\n")
        git(repo, "add", ".")
        git(repo, "commit", "-q", "-m", "only")

        val failure = assertThrows(GradleException::class.java) { task(repo, null, listOf()).verify() }
        assertTrue(failure.message!!.contains("-Ppickleflow.coverage.base"), failure.message)
    }

    private fun task(repo: File, base: String?, reports: List<File>): VerifyNewCodeCoverageTask {
        val project = ProjectBuilder.builder().withProjectDir(repo).build()
        return project.tasks.register("verifyNewCodeCoverage${counter++}", VerifyNewCodeCoverageTask::class.java) {
            this.reports.from(reports)
            sourceRoots.from(File(repo, "m/src/main/java"))
            repository.set(repo)
            if (base != null) {
                this.base.set(base)
            }
            minimum.set(0.8)
            reportFile.set(File(repo, "build/new-code-coverage${counter}.txt"))
        }.get()
    }

    private var counter = 0

    private fun report(file: File, pkg: String, source: String, lines: Map<Int, Boolean>): File {
        file.writeText(buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd">""")
            append("""<report name="r"><package name="$pkg"><sourcefile name="$source">""")
            for ((nr, covered) in lines) {
                append("""<line nr="$nr" mi="${if (covered) 0 else 2}" ci="${if (covered) 2 else 0}" mb="0" cb="0"/>""")
            }
            append("</sourcefile></package></report>")
        })
        return file
    }

    private fun git(dir: File, vararg args: String): String {
        val process = ProcessBuilder(listOf("git") + args).directory(dir).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        check(process.waitFor(1, TimeUnit.MINUTES) && process.exitValue() == 0) { "git ${args.toList()}: $out" }
        return out
    }
}
