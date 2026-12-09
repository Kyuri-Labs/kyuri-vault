import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.register
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport

/**
 * Convention for the SDK coverage gate (design D10): line coverage of the debug production code of the module,
 * combining the JVM unit tests (`.exec`) and the connected instrumented tests (`.ec`).
 *
 * Neither task runs tests. `vaultSdkCoverageReport` and `vaultSdkCoverageVerification` only read the coverage data
 * that `testDebugUnitTest` and `connectedDebugAndroidTest` wrote, and fail with a clear message when either is
 * missing, so the gate can never pass on unit coverage alone. Only generated classes are excluded.
 */
class CoverageConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("jacoco")

            extensions.configure<LibraryExtension> {
                buildTypes.getByName("debug") {
                    enableUnitTestCoverage = true
                    enableAndroidTestCoverage = true
                }
            }

            val build = layout.buildDirectory
            // Production classes of this module only: Kotlin and Java debug output, never tests or other modules.
            val classDirs = files(
                fileTree(build.dir("tmp/kotlin-classes/debug")) { exclude(GENERATED_CLASSES) },
                fileTree(build.dir("intermediates/javac/debug/compileDebugJavaWithJavac/classes")) {
                    exclude(GENERATED_CLASSES)
                },
            ).builtBy("compileDebugKotlin", "compileDebugJavaWithJavac")
            val sourceDirs = files("src/main/kotlin", "src/main/java")
            val unitData = fileTree(build.dir("outputs/unit_test_code_coverage/debugUnitTest")) { include("**/*.exec") }
            val connectedData = fileTree(build.dir("outputs/code_coverage/debugAndroidTest/connected")) {
                include("**/*.ec")
            }
            val projectPath = path

            fun requireData() {
                if (unitData.isEmpty) {
                    throw GradleException("No unit-test coverage data. Run $projectPath:testDebugUnitTest first.")
                }
                if (connectedData.isEmpty) {
                    throw GradleException(
                        "No instrumented coverage data. Run $projectPath:connectedDebugAndroidTest first " +
                            "(an emulator or device is required); the gate never passes on unit coverage alone.",
                    )
                }
            }

            val report = tasks.register<JacocoReport>("vaultSdkCoverageReport") {
                group = "verification"
                description = "Combined unit and instrumented line coverage report of the debug code."
                classDirectories.setFrom(classDirs)
                sourceDirectories.setFrom(sourceDirs)
                executionData.setFrom(unitData, connectedData)
                reports {
                    xml.required.set(true)
                    html.required.set(true)
                }
                doFirst { requireData() }
            }

            val verification = tasks.register<JacocoCoverageVerification>("vaultSdkCoverageVerification") {
                group = "verification"
                description = "Fails if combined unit and instrumented line coverage is below $MIN_LINE_COVERAGE."
                classDirectories.setFrom(classDirs)
                sourceDirectories.setFrom(sourceDirs)
                executionData.setFrom(unitData, connectedData)
                violationRules {
                    rule {
                        limit {
                            counter = "LINE"
                            value = "COVEREDRATIO"
                            minimum = MIN_LINE_COVERAGE.toBigDecimal()
                        }
                    }
                }
                doFirst { requireData() }
                // Produce the report too, so a failing gate leaves the HTML to inspect.
                finalizedBy(report)
            }
            verification.configure { mustRunAfter("testDebugUnitTest", "connectedDebugAndroidTest") }
        }
    }

    private companion object {
        const val MIN_LINE_COVERAGE = "0.80"

        // Generated classes only; no hand-written SDK code may be excluded.
        val GENERATED_CLASSES = listOf("**/R.class", "**/R$*.class", "**/BuildConfig.*", "**/*\$WhenMappings.*")
    }
}
