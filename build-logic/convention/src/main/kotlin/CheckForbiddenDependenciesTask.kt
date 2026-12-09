import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction

/**
 * Fails when the module declares a dependency on a crypto, database or network library.
 * Only dependencies declared directly are inspected (computed at configuration time, as
 * `group:name` strings); transitive artifacts coming through `:vault-sdk` are not.
 */
abstract class CheckForbiddenDependenciesTask : DefaultTask() {
    /** Declared external dependencies as `group:name`. */
    @get:Input
    abstract val declaredDependencies: ListProperty<String>

    /** Forbidden group ids; a dependency matches when its group equals or is nested under one. */
    @get:Input
    abstract val forbiddenGroups: ListProperty<String>

    /** Path of the inspected module, used only in the failure message. */
    @get:Input
    abstract val modulePath: Property<String>

    /** Sentence appended to the failure message to explain why the dependency is forbidden here. */
    @get:Input
    abstract val hint: Property<String>

    init {
        hint.convention("Crypto, database and network libraries belong to :vault-sdk only.")
    }

    @TaskAction
    fun check() {
        val forbidden = forbiddenGroups.get()
        val violations = declaredDependencies.get().distinct().filter { dep ->
            val group = dep.substringBefore(':')
            forbidden.any { group == it || group.startsWith("$it.") }
        }
        if (violations.isNotEmpty()) {
            throw GradleException(
                "Forbidden dependencies declared in ${modulePath.get()}: ${violations.joinToString()}. " +
                    hint.get(),
            )
        }
    }
}
