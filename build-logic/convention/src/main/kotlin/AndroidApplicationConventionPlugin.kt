import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

/**
 * Convention for the Android application module: AGP application with the Kotlin Android plugin,
 * Compose, JUnit 5 for JVM tests, the shared SDK levels and the boundary guards `checkForbiddenDependencies` and
 * `checkNoInternetPermission`, both wired into `check`.
 */
class AndroidApplicationConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.application")
            pluginManager.apply("org.jetbrains.kotlin.android")
            pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
            pluginManager.apply("de.mannodermaus.android-junit5")

            extensions.configure<ApplicationExtension> {
                compileSdk = COMPILE_SDK
                defaultConfig {
                    minSdk = MIN_SDK
                    targetSdk = TARGET_SDK
                    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                }
                compileOptions {
                    sourceCompatibility = JavaVersion.toVersion(JVM_TOOLCHAIN)
                    targetCompatibility = JavaVersion.toVersion(JVM_TOOLCHAIN)
                }
                buildFeatures {
                    compose = true
                }
                lint {
                    abortOnError = true
                    // See AndroidLibraryConventionPlugin: versions are pinned deliberately.
                    disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
                }
            }

            extensions.configure<KotlinAndroidProjectExtension> {
                jvmToolchain(JVM_TOOLCHAIN)
            }

            dependencies {
                add("testImplementation", platform(libs.findLibrary("junit-bom").get()))
                add("testImplementation", libs.findLibrary("junit-jupiter").get())
                add("testRuntimeOnly", libs.findLibrary("junit-platform-launcher").get())
                add("testImplementation", libs.findLibrary("kotlinx-coroutines-test").get())
            }

            registerForbiddenDependenciesCheck()
            registerNoInternetPermissionChecks()
            registerNoQaPublicationCheck()
            registerConnectedTestResultsChecks()
        }
    }

    private fun Project.registerNoQaPublicationCheck() {
        val task = tasks.register<CheckNoQaPublicationTask>("checkNoQaPublication") {
            group = "verification"
            description = "Fails if a CI workflow publishes, bundles, uploads or assembles the qa build type."
            workflowFiles.from(
                rootProject.fileTree(rootProject.layout.projectDirectory.dir(".github/workflows")) {
                    include("*.yml", "*.yaml")
                },
            )
        }
        tasks.named("check") { dependsOn(task) }
    }

    private fun Project.registerForbiddenDependenciesCheck() {
        val forbidden = listOf(
            "net.zetetic",
            "androidx.room",
            "androidx.sqlite",
            "com.squareup.okhttp3",
            "org.bouncycastle",
            "com.lambdapioneer.argon2kt",
            "com.google.crypto.tink",
        )
        val task = tasks.register<CheckForbiddenDependenciesTask>("checkForbiddenDependencies") {
            group = "verification"
            description = "Fails if a crypto, database or network library is declared directly in this module."
            forbiddenGroups.set(forbidden)
            modulePath.set(this@registerForbiddenDependenciesCheck.path)
            // Evaluated lazily so dependencies declared after the plugin is applied are seen.
            declaredDependencies.set(
                provider {
                    configurations.flatMap { configuration ->
                        configuration.dependencies
                            .filter { it !is ProjectDependency && it.group != null }
                            .map { "${it.group}:${it.name}" }
                    }
                },
            )
        }
        tasks.named("check") { dependsOn(task) }
    }

    private fun Project.registerNoInternetPermissionChecks() {
        val aggregate = tasks.register("checkNoInternetPermission") {
            group = "verification"
            description = "Fails if the merged manifest of any app variant requests android.permission.INTERNET."
        }
        // onVariants only covers shipped variants; androidTest manifests are nested and not visited here.
        extensions.getByType<ApplicationAndroidComponentsExtension>().onVariants { variant ->
            val variantTask = tasks.register<CheckNoInternetPermissionTask>(
                "check${variant.name.replaceFirstChar { it.uppercase() }}NoInternetPermission",
            ) {
                mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            }
            aggregate.configure { dependsOn(variantTask) }
        }
        tasks.named("check") { dependsOn(aggregate) }
    }
}
