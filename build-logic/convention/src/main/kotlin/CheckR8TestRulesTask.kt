import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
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

    /**
     * Strict mode, for the `qa`-only rules file (design D14): when not empty, every rule must be exactly
     * `-keep class <entry> { *; }` with an entry of this list (for example `androidx.tracing.**`), and each entry
     * must appear exactly once; nothing else is accepted, so no other package and no broader wildcard.
     */
    @get:Input
    @get:Optional
    abstract val exactKeepPatterns: ListProperty<String>

    @TaskAction
    fun check() {
        val violations = findViolations(
            rulesFile.get().asFile.readText(),
            allowedPackages.get(),
            exactKeepPatterns.getOrElse(emptyList()),
        )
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

        private val EXACT_RULE = Regex("""^-keep\s+class\s+(\S+)\s*\{\s*\*;\s*\}$""")

        fun findViolations(
            content: String,
            allowedPackages: List<String>,
            exactKeepPatterns: List<String> = emptyList(),
        ): List<String> {
            val rules = splitRules(content)
            val perRule = rules.mapNotNull { rule ->
                if (exactKeepPatterns.isEmpty()) {
                    violationOf(rule, allowedPackages)
                } else {
                    violationOf(rule, allowedPackages)
                        ?: exactViolation(rule, exactKeepPatterns)
                }
            }
            return perRule + countViolations(rules, exactKeepPatterns)
        }

        /** Strict mode: each listed pattern must appear exactly once, so the file holds exactly the listed rules. */
        private fun countViolations(rules: List<String>, exact: List<String>): List<String> {
            val found = rules.mapNotNull { EXACT_RULE.matchEntire(it)?.groupValues?.get(1) }
            return exact.mapNotNull { pattern ->
                when (val count = found.count { it == pattern }) {
                    1 -> null
                    0 -> "missing the listed rule '-keep class $pattern { *; }'"
                    else -> "the rule for '$pattern' appears $count times"
                }
            }
        }

        private fun exactViolation(rule: String, exact: List<String>): String? {
            val pattern = EXACT_RULE.matchEntire(rule)?.groupValues?.get(1)
            return if (pattern in exact) null else "not an exact '-keep class <listed> { *; }' rule: $rule"
        }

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
