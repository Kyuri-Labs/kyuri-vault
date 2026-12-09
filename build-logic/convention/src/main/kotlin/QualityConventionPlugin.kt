import dev.detekt.gradle.extensions.DetektExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/**
 * Convention for static analysis: detekt with the shared `config/detekt/detekt.yml`.
 *
 * The shared config forbids imports of `com.kyuri.vault.internal.*`. The SDK legitimately imports its
 * own internals, so `:vault-sdk` layers `config/detekt/detekt-sdk.yml` on top to switch that rule off.
 */
class QualityConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("dev.detekt")

            val configDir = rootProject.layout.projectDirectory.dir("config/detekt")
            extensions.configure<DetektExtension> {
                buildUponDefaultConfig.set(true)
                val configs = mutableListOf(configDir.file("detekt.yml"))
                if (path == ":vault-sdk" || path == ":vault-sdk-r8test") configs += configDir.file("detekt-sdk.yml")
                config.setFrom(configs)
                source.setFrom(
                    "src/main/kotlin",
                    "src/main/java",
                    "src/test/kotlin",
                    "src/androidTest/kotlin",
                )
            }
        }
    }
}
