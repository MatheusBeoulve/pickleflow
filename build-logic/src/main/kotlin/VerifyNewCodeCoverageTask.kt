import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.xml.parsers.SAXParserFactory

/**
 * Fails the build when the code a change adds or edits is less covered than [minimum]: the lines of the source files
 * under [sourceRoots] that differ from [base], committed or not, and the files git does not track yet, measured by the
 * JaCoCo XML [reports] of the run. A line counts as JaCoCo counts it: covered when one of its instructions ran; lines
 * without instructions (comments, declarations, imports) count neither way.
 *
 * Without a [base], the change is what the branch adds to its upstream: `git merge-base HEAD @{upstream}`, else
 * `origin/main`. CI names it: the commit before a push, or the pull request's target.
 */
abstract class VerifyNewCodeCoverageTask : DefaultTask() {

    /** The JaCoCo XML reports measuring the code under [sourceRoots]. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val reports: ConfigurableFileCollection

    /** The source directories whose changed lines count: what [reports] measure. */
    @get:Internal
    abstract val sourceRoots: ConfigurableFileCollection

    /** The repository's working tree. */
    @get:Internal
    abstract val repository: DirectoryProperty

    /** The revision the change is measured from; absent, the upstream's merge base. */
    @get:Optional
    @get:Input
    abstract val base: Property<String>

    /** The least share of changed lines the tests must run, from 0 to 1. */
    @get:Input
    abstract val minimum: Property<Double>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    init {
        // the change is git's state, which no input names
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun verify() {
        val root = repository.get().asFile
        val git = Git(root)
        val baseRevision = base.orNull?.takeIf { it.isNotBlank() } ?: git.defaultBase()
        val roots = sourceRoots.files.filter { it.isDirectory }.map { it.canonicalFile }
        val rootPaths = roots.map { it.relativeTo(root.canonicalFile).invariantSeparatorsPath }
        val changed = NewCodeCoverage.parseDiff(git.run("diff", "--unified=0", "--no-color", "--no-ext-diff",
            "--diff-filter=AMR", "--find-renames", baseRevision, "--", *rootPaths.toTypedArray()))
            .toMutableMap()
        for (untracked in git.run("ls-files", "--others", "--exclude-standard", "--", *rootPaths.toTypedArray())
            .lines().filter { it.isNotBlank() }) {
            val lines = File(root, untracked).readLines().size
            changed[untracked] = (1..lines).toSortedSet()
        }
        val measured = NewCodeCoverage.readReports(reports.files.filter { it.isFile })
        val result = NewCodeCoverage.measure(root.canonicalFile, roots, changed, measured)

        val text = result.describe(baseRevision, minimum.get())
        reportFile.get().asFile.apply { parentFile.mkdirs() }.writeText(text)
        if (result.total > 0 && result.ratio < minimum.get()) {
            throw GradleException(text + "Cover the lines above with tests, or the new code stays under "
                    + percent(minimum.get()) + ". Report: " + reportFile.get().asFile)
        }
        logger.lifecycle(text.lineSequence().first())
    }

    private class Git(private val dir: File) {

        fun defaultBase(): String {
            for (upstream in listOf("@{upstream}", "origin/main")) {
                val base = runOrNull("merge-base", "HEAD", upstream)
                if (base != null) {
                    return base.trim()
                }
            }
            throw GradleException("No base to measure new code from: this branch has no upstream and there is no "
                    + "origin/main. Name one with -Ppickleflow.coverage.base=<revision> or PICKLEFLOW_COVERAGE_BASE.")
        }

        fun run(vararg args: String): String =
            runOrNull(*args) ?: throw GradleException("git ${args.joinToString(" ")} failed in $dir")

        private fun runOrNull(vararg args: String): String? {
            val process = ProcessBuilder(listOf("git", "-c", "core.quotepath=off") + args)
                .directory(dir)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val out = process.inputStream.bufferedReader().readText()
            if (!process.waitFor(2, TimeUnit.MINUTES)) {
                process.destroyForcibly()
                return null
            }
            return if (process.exitValue() == 0) out else null
        }
    }
}

/**
 * What [VerifyNewCodeCoverageTask] reads and counts, apart from git and Gradle. A source file's measured lines are a
 * map of the line numbers that hold instructions to whether one of them ran.
 */
object NewCodeCoverage {

    /** The changed lines of one file that hold instructions, and those the tests ran. */
    data class FileResult(val path: String, val covered: Int, val total: Int, val missed: List<Int>)

    data class Result(val files: List<FileResult>) {
        val covered: Int get() = files.sumOf { it.covered }
        val total: Int get() = files.sumOf { it.total }
        val ratio: Double get() = if (total == 0) 1.0 else covered.toDouble() / total

        fun describe(base: String, minimum: Double): String = buildString {
            if (total == 0) {
                append("New code coverage: no changed lines with code since ${base.take(12)}\n")
                return@buildString
            }
            append(String.format(Locale.ROOT, "New code coverage: %s of %d changed lines (minimum %s) since %s%n",
                percent(ratio), total, percent(minimum), base.take(12)))
            for ((path, covered, total, missed) in files.sortedBy { it.path }) {
                append(String.format(Locale.ROOT, "  %-8s %3d/%-3d %s", percent(covered.toDouble() / total),
                    covered, total, path))
                if (missed.isNotEmpty()) {
                    append("  not run: ").append(ranges(missed))
                }
                append('\n')
            }
        }
    }

    /** The lines each file has after the change, from `git diff --unified=0`: path to added or changed lines. */
    fun parseDiff(diff: String): Map<String, Set<Int>> {
        val changed = linkedMapOf<String, MutableSet<Int>>()
        var current: MutableSet<Int>? = null
        val hunk = Regex("""^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@""")
        for (line in diff.lineSequence()) {
            when {
                line.startsWith("+++ ") -> {
                    val path = line.removePrefix("+++ ")
                    current = if (path == "/dev/null") null
                    else changed.getOrPut(path.removePrefix("b/")) { sortedSetOf() }
                }
                line.startsWith("@@") -> {
                    val match = hunk.find(line) ?: continue
                    val start = match.groupValues[1].toInt()
                    val count = match.groupValues[2].ifEmpty { "1" }.toInt()
                    current?.addAll(start until start + count)
                }
            }
        }
        return changed.filterValues { it.isNotEmpty() }
    }

    /** What JaCoCo XML reports measured: `package/SourceFile.java` to its lines; a line ran if any report ran it. */
    fun readReports(reports: Collection<File>): Map<String, Map<Int, Boolean>> {
        val measured = hashMapOf<String, MutableMap<Int, Boolean>>()
        val factory = SAXParserFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        for (report in reports) {
            factory.newSAXParser().parse(report, object : DefaultHandler() {
                private var pkg = ""
                private var lines: MutableMap<Int, Boolean>? = null

                override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                    when (qName) {
                        "package" -> pkg = attributes.getValue("name")
                        "sourcefile" -> {
                            val name = attributes.getValue("name")
                            lines = measured.getOrPut(if (pkg.isEmpty()) name else "$pkg/$name") { hashMapOf() }
                        }
                        "line" -> {
                            val nr = attributes.getValue("nr").toInt()
                            val covered = attributes.getValue("ci").toInt() > 0
                            lines?.merge(nr, covered, Boolean::or)
                        }
                    }
                }

                override fun endElement(uri: String?, localName: String?, qName: String) {
                    if (qName == "sourcefile") {
                        lines = null
                    }
                }
            })
        }
        return measured
    }

    /**
     * @param root     the repository, which the changed paths are relative to
     * @param roots    the source directories whose files count
     * @param changed  the changed lines, by path relative to [root]
     * @param measured what the reports measured, by path relative to a source directory
     */
    fun measure(root: File, roots: List<File>, changed: Map<String, Set<Int>>, measured: Map<String, Map<Int, Boolean>>): Result {
        val files = mutableListOf<FileResult>()
        for ((path, lines) in changed) {
            val file = File(root, path).canonicalFile
            val sourceRoot = roots.firstOrNull { file.startsWith(it) } ?: continue
            val known = measured[file.relativeTo(sourceRoot).invariantSeparatorsPath] ?: continue
            val counted = lines.filter { it in known }
            if (counted.isNotEmpty()) {
                val missed = counted.filter { known[it] == false }.sorted()
                files += FileResult(path, counted.size - missed.size, counted.size, missed)
            }
        }
        return Result(files)
    }

    /** `3, 7-9, 12` for lines 3, 7, 8, 9 and 12. */
    fun ranges(lines: List<Int>): String {
        val parts = mutableListOf<String>()
        var start = lines.first()
        var end = start
        for (line in lines.drop(1)) {
            if (line == end + 1) {
                end = line
            } else {
                parts += if (start == end) "$start" else "$start-$end"
                start = line
                end = line
            }
        }
        parts += if (start == end) "$start" else "$start-$end"
        return parts.joinToString(", ")
    }
}

private fun percent(ratio: Double): String = String.format(Locale.ROOT, "%.1f%%", ratio * 100)

/** The least share of the lines a change adds or edits that the tests must run. */
const val NEW_CODE_MINIMUM: Double = 0.80

/**
 * Registers `verifyNewCodeCoverage` on [project], measuring [sourceRoots] by the JaCoCo XML [reports], and makes
 * `check` run it. The base is `-Ppickleflow.coverage.base`, else `PICKLEFLOW_COVERAGE_BASE`, else the upstream's.
 */
fun registerNewCodeCoverage(project: org.gradle.api.Project, reports: Any, sourceRoots: Any) {
    val verify = project.tasks.register("verifyNewCodeCoverage", VerifyNewCodeCoverageTask::class.java) {
        group = "verification"
        description = "Fails when the tests run less than ${(NEW_CODE_MINIMUM * 100).toInt()}% of the changed lines."
        this.reports.from(reports)
        this.sourceRoots.from(sourceRoots)
        repository.set(project.rootProject.layout.projectDirectory)
        base.set(project.providers.gradleProperty("pickleflow.coverage.base")
            .orElse(project.providers.environmentVariable("PICKLEFLOW_COVERAGE_BASE")))
        minimum.set(NEW_CODE_MINIMUM)
        reportFile.set(project.layout.buildDirectory.file("reports/new-code-coverage/report.txt"))
    }
    project.tasks.named("check") { dependsOn(verify) }
}
