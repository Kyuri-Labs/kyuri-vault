import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/** Fails when the merged manifest of an app variant requests `android.permission.INTERNET`. */
abstract class CheckNoInternetPermissionTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @TaskAction
    fun check() {
        val manifest = mergedManifest.get().asFile
        val requested = Regex("""<uses-permission(?:-sdk-23)?\s[^>]*android:name\s*=\s*"android\.permission\.INTERNET"""")
            .containsMatchIn(manifest.readText())
        if (requested) {
            throw GradleException(
                "android.permission.INTERNET found in the merged manifest ${manifest.path}. " +
                    "The app must not request network access (RNF-07).",
            )
        }
    }
}
