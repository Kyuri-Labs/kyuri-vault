import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.gradle.kotlin.dsl.register
import com.android.build.api.variant.AndroidComponentsExtension
import org.w3c.dom.Element

/**
 * Fails unless the JUnit XML results of one `connected<Variant>AndroidTest` run show at least one executed test and
 * no failure or error.
 *
 * Why: when the instrumentation process crashes before the first test (for example a class missing at runner
 * startup), AGP writes a single `android-test` / `testRunFailed` failure to the XML but the Gradle task still
 * succeeds with exit code 0, so CI would stay green without running anything. A crash after some tests already
 * fails the task; this check covers the startup case and also an empty run.
 *
 * Executed means not skipped: a run where every test was skipped (for example the smoke test on `debug`, which
 * skips itself through an assumption) does not count. The rule holds per device: AGP writes one results file per
 * device, and a device that dropped offline during the run gets an empty file while the task still succeeds.
 */
@UntrackedTask(because = "It must re-read the results of every run, even when they did not change.")
abstract class CheckConnectedTestResultsTask : DefaultTask() {
    @get:Internal
    abstract val resultsDir: DirectoryProperty

    @TaskAction
    fun check() {
        val dir = resultsDir.get().asFile
        val files = dir.walkTopDown().filter { it.isFile && it.name.startsWith("TEST-") && it.name.endsWith(".xml") }.toList()
        val perFile = files.associateWith { parse(it) }
        val totals = perFile.values.fold(Totals()) { acc, fileTotals -> acc + fileTotals }
        val problems = buildList {
            if (files.isEmpty()) add("no JUnit XML results under $dir")
            if (totals.executed < 1) add("no test was executed (${totals.tests} reported, ${totals.skipped} skipped)")
            // AGP writes one file per device. A device that went offline gets an empty file while the task still
            // succeeds, so the other devices' results must not hide it.
            perFile.filter { (_, fileTotals) -> fileTotals.executed < 1 }.keys.sortedBy { it.name }.forEach {
                if (totals.executed > 0) add("no test was executed on the device of ${it.name}")
            }
            if (totals.failures > 0) add("${totals.failures} failure(s)")
            if (totals.errors > 0) add("${totals.errors} error(s)")
        }
        if (problems.isNotEmpty()) {
            val details = totals.failedCases.take(MAX_LISTED).joinToString("") { "\n - $it" }
            throw GradleException(
                "Instrumented test results are not acceptable: ${problems.joinToString("; ")}.$details\n" +
                    "A crash of the test process before the first test is reported this way; see the logcat.",
            )
        }
        logger.lifecycle(
            "Instrumented test results OK: ${totals.executed} executed, ${totals.skipped} skipped, " +
                "on ${files.size} device(s).",
        )
    }

    internal data class Totals(
        val tests: Int = 0,
        val skipped: Int = 0,
        val failures: Int = 0,
        val errors: Int = 0,
        val failedCases: List<String> = emptyList(),
    ) {
        val executed: Int get() = tests - skipped

        operator fun plus(other: Totals) = Totals(
            tests + other.tests,
            skipped + other.skipped,
            failures + other.failures,
            errors + other.errors,
            failedCases + other.failedCases,
        )
    }

    internal companion object {
        private const val MAX_LISTED = 10
        private const val RUN_FAILURE_SUITE = "android-test"

        /** Sums every `<testsuite>` of one file. An unreadable file counts as an error, never as a pass. */
        fun parse(file: File): Totals = try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                // Results are local build outputs, but there is no reason to resolve anything external.
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }
            val document = factory.newDocumentBuilder().parse(file)
            val suites = document.getElementsByTagName("testsuite")
            (0 until suites.length).map { suites.item(it) as Element }.fold(Totals()) { acc, suite ->
                // AGP's synthetic suite for a run that did not complete is a failure, never an executed test.
                val synthetic = suite.getAttribute("name") == RUN_FAILURE_SUITE
                acc + Totals(
                    tests = if (synthetic) 0 else suite.intAttr("tests"),
                    skipped = suite.intAttr("skipped"),
                    failures = suite.intAttr("failures"),
                    errors = suite.intAttr("errors"),
                    failedCases = failedCases(suite),
                )
            }
        } catch (e: Exception) {
            Totals(errors = 1, failedCases = listOf("${file.name}: unreadable results (${e.javaClass.simpleName})"))
        }

        private fun Element.intAttr(name: String): Int = getAttribute(name).toIntOrNull() ?: 0

        private fun failedCases(suite: Element): List<String> {
            val cases = suite.getElementsByTagName("testcase")
            return (0 until cases.length).map { cases.item(it) as Element }
                .filter { it.getElementsByTagName("failure").length + it.getElementsByTagName("error").length > 0 }
                .map { "${it.getAttribute("classname")}.${it.getAttribute("name")}" }
        }
    }
}

private val CONNECTED_TASK = Regex("""connected(\w+)AndroidTest""")

/**
 * Finalizes every `connected<Variant>AndroidTest` task of the module with a [CheckConnectedTestResultsTask] over
 * that variant's results, so a crashed run fails both locally and in CI. The results folder is emptied before the
 * run, so results of an earlier run can never be read as this run's.
 *
 * The checks are registered per variant (task registration is not allowed inside `configureEach`); the connected
 * tasks, created later by AGP, only reference them by name.
 */
internal fun Project.registerConnectedTestResultsChecks() {
    extensions.getByType(AndroidComponentsExtension::class.java).onVariants { variant ->
        val suffix = variant.name.replaceFirstChar { it.uppercaseChar() }
        tasks.register<CheckConnectedTestResultsTask>(checkTaskName(suffix)) {
            group = "verification"
            description = "Fails if the ${variant.name} instrumented run executed no test or reported a failure or error."
            resultsDir.set(layout.buildDirectory.dir(resultsPath(variant.name)))
        }
    }
    tasks.configureEach {
        val suffix = CONNECTED_TASK.matchEntire(name)?.groupValues?.get(1) ?: return@configureEach
        val resultsFolder = layout.buildDirectory.dir(resultsPath(suffix.replaceFirstChar { it.lowercaseChar() }))
            .get().asFile
        doFirst { resultsFolder.deleteRecursively() }
        finalizedBy(checkTaskName(suffix))
    }
}

private fun checkTaskName(variantSuffix: String) = "check${variantSuffix}ConnectedTestResults"

private fun resultsPath(variantName: String) = "outputs/androidTest-results/connected/$variantName"
