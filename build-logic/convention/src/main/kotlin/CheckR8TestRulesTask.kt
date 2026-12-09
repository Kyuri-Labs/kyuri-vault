import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Guards the minified proof (design D1): the R8 rules of the test module may keep test classes and test
 * frameworks only. A rule that keeps SDK, argon2kt or SQLCipher code would let the test pass without the SDK's
 * own `consumer-rules.pro` being enough.
 *
 * Fails when [rulesFile] has
 * - a `-keep*` rule whose class pattern is outside [allowedPackages] (this includes wildcard-everything patterns
 *   such as `*` and `**`), or one it cannot parse;
 * - `-dontobfuscate`, `-dontshrink` or `-dontoptimize`, which would silently void the proof;
 * - `-include`, which would pull in rules this check cannot see.
 */
abstract class CheckR8TestRulesTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val rulesFile: RegularFileProperty

    /** Package prefixes a `-keep*` class pattern may start with (the pattern itself or `<prefix>.` and more). */
    @get:Input
    abstract val allowedPackages: ListProperty<String>

    @TaskAction
    fun check() {
        val violations = findViolations(rulesFile.get().asFile.readText(), allowedPackages.get())
        if (violations.isNotEmpty()) {
            throw GradleException(
                "${rulesFile.get().asFile.name} must keep only test classes and frameworks " +
                    "(allowed: ${allowedPackages.get().joinToString()}):\n" +
                    violations.joinToString("\n") { " - $it" },
            )
        }
    }

    internal companion object {
        private val CLASS_KEYWORDS = setOf("class", "interface", "enum", "@interface")
        private val FORBIDDEN_DIRECTIVES = setOf("-dontobfuscate", "-dontshrink", "-dontoptimize", "-include")
        private val KEEP_WITHOUT_CLASS_PATTERN =
            setOf("-keepattributes", "-keeppackagenames", "-keepdirectories", "-keepparameternames")

        fun findViolations(content: String, allowedPackages: List<String>): List<String> =
            splitRules(content).mapNotNull { rule -> violationOf(rule, allowedPackages) }

        /** Comments removed; one entry per rule (a rule starts at a `-` outside braces). */
        private fun splitRules(content: String): List<String> {
            val rules = mutableListOf<StringBuilder>()
            var depth = 0
            for (raw in content.lines()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                if (depth == 0 && line.startsWith("-")) rules += StringBuilder()
                rules.lastOrNull()?.append(line)?.append(' ')
                depth += line.count { it == '{' } - line.count { it == '}' }
            }
            return rules.map { it.toString().trim() }
        }

        private fun violationOf(rule: String, allowedPackages: List<String>): String? {
            val header = rule.substringBefore('{').trim()
            val directive = header.substringBefore(' ').substringBefore(',')
            return when {
                directive in FORBIDDEN_DIRECTIVES -> "$directive voids the proof"
                directive.startsWith("-keep") && directive !in KEEP_WITHOUT_CLASS_PATTERN ->
                    keepViolation(header, directive, allowedPackages)
                else -> null
            }
        }

        private fun keepViolation(header: String, directive: String, allowedPackages: List<String>): String? {
            val tokens = header.substringAfter(' ', "").replace(",", " ").trim().split(Regex("\\s+"))
            val keyword = tokens.indexOfFirst { it in CLASS_KEYWORDS }
            val pattern = if (keyword >= 0) tokens.getOrNull(keyword + 1) else null
            return when {
                pattern == null -> "cannot read the class pattern of: $header"
                allowedPackages.none { pattern == it || pattern.startsWith("$it.") } ->
                    "$directive keeps '$pattern', outside the allowed packages"
                else -> null
            }
        }
    }
}
