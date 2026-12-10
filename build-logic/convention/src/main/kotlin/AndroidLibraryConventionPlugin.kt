import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.register
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

/**
 * Convention for Android library modules: AGP library with the Kotlin Android plugin, strict explicit API, KGP ABI validation,
 * strict Android Lint and JUnit 5 for JVM tests.
 */
class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.library")
            pluginManager.apply("org.jetbrains.kotlin.android")
            pluginManager.apply("de.mannodermaus.android-junit5")

            extensions.configure<LibraryExtension> {
                compileSdk = COMPILE_SDK
                defaultConfig {
                    minSdk = MIN_SDK
                    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                }
                compileOptions {
                    sourceCompatibility = JavaVersion.toVersion(JVM_TOOLCHAIN)
                    targetCompatibility = JavaVersion.toVersion(JVM_TOOLCHAIN)
                }
                lint {
                    warningsAsErrors = true
                    abortOnError = true
                    // Test sources call platform APIs too (Keystore, KeyInfo); NewApi and the other
                    // checks must see them, or a call above minSdk only fails on a device (design D12).
                    checkTestSources = true
                    // Versions are pinned deliberately (design D9) and updated by Dependabot; these
                    // checks query remote repositories and would fail the build whenever a newer
                    // release is published.
                    disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
                }
            }

            extensions.configure<KotlinAndroidProjectExtension> {
                jvmToolchain(JVM_TOOLCHAIN)
                explicitApi()
                @OptIn(ExperimentalAbiValidation::class)
                abiValidation()
            }

            dependencies {
                add("testImplementation", platform(libs.findLibrary("junit-bom").get()))
                add("testImplementation", libs.findLibrary("junit-jupiter").get())
                add("testRuntimeOnly", libs.findLibrary("junit-platform-launcher").get())
                add("testImplementation", libs.findLibrary("kotlinx-coroutines-test").get())
                add("androidTestImplementation", libs.findLibrary("androidx-test-runner").get())
                add("androidTestImplementation", libs.findLibrary("androidx-test-core").get())
                add("androidTestImplementation", libs.findLibrary("androidx-test-ext-junit").get())
            }

            registerTestOnlyDependenciesCheck()
            registerConnectedTestResultsChecks()
        }
    }

    /**
     * Bouncy Castle is only the independent Argon2id cross-check of the instrumented tests (design D11).
     * It must never reach a configuration that ships with the library: `implementation`, `api`, `runtimeOnly`
     * or `compileOnly`, including their per-variant forms such as `debugImplementation`.
     */
    private fun Project.registerTestOnlyDependenciesCheck() {
        val shippedSuffixes = listOf("implementation", "api", "runtimeOnly", "compileOnly", "compileOnlyApi")
        val task = tasks.register<CheckForbiddenDependenciesTask>("checkForbiddenDependencies") {
            group = "verification"
            description = "Fails if a test-only library is declared in a configuration that ships with this module."
            forbiddenGroups.set(listOf("org.bouncycastle"))
            modulePath.set(this@registerTestOnlyDependenciesCheck.path)
            hint.set("Bouncy Castle is allowed only as androidTestImplementation (test-only cross-check).")
            // Evaluated lazily so dependencies declared after the plugin is applied are seen.
            declaredDependencies.set(
                provider {
                    configurations
                        .filter { configuration ->
                            val name = configuration.name
                            !name.contains("test", ignoreCase = true) &&
                                shippedSuffixes.any { name.endsWith(it, ignoreCase = true) }
                        }
                        .flatMap { configuration ->
                            configuration.dependencies
                                .filter { it !is ProjectDependency && it.group != null }
                                .map { "${it.group}:${it.name}" }
                        }
                },
            )
        }
        tasks.named("check") { dependsOn(task) }
    }
}
