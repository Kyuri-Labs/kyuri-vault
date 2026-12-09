import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType

internal const val MIN_SDK = 30
internal const val COMPILE_SDK = 37
internal const val TARGET_SDK = 37
internal const val JVM_TOOLCHAIN = 17

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")
