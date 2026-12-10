import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Guards the `qa` build type of `:app` (design D14): it is minified, debug-signed and meant for tests only, so no CI
 * step may publish, bundle, upload or assemble it. Fails when a workflow file (comments ignored) names a Gradle task
 * `publish*Qa*`, `bundle*Qa*`, `upload*Qa*` or `assemble*Qa*`, or points at the `qa` APK/AAB output folders.
 * Running the tests (`connectedQaAndroidTest`) is allowed: it builds the APK but never ships it.
 */
abstract class CheckNoQaPublicationTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val workflowFiles: ConfigurableFileCollection

    @TaskAction
    fun check() {
        val violations = workflowFiles.files.sortedBy { it.name }.flatMap { file ->
            findViolations(file.readText()).map { "${file.name}: $it" }
        }
        if (violations.isNotEmpty()) {
            throw GradleException(
                "The qa build type is for tests only and must not be published or uploaded:\n" +
                    violations.joinToString("\n") { " - $it" },
            )
        }
    }

    internal companion object {
        private val QA_TASK = Regex("""(?:publish|bundle|upload|assemble)\w*Qa(?![a-z])""")
        private val QA_OUTPUT = Regex("""outputs/(?:apk|bundle)/qa(?![A-Za-z])""")

        fun findViolations(content: String): List<String> =
            content.lines().mapNotNull { raw ->
                val line = raw.substringBefore(" #").trim()
                if (line.startsWith("#")) return@mapNotNull null
                if (QA_TASK.containsMatchIn(line) || QA_OUTPUT.containsMatchIn(line)) line else null
            }
    }
}
