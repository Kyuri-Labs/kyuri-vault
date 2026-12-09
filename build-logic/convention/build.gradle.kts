plugins {
    `kotlin-dsl`
}

group = "com.kyuri.buildlogic"

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(libs.android.gradlePlugin)
    implementation(libs.kotlin.gradlePlugin)
    implementation(libs.kotlin.composeGradlePlugin)
    implementation(libs.detekt.gradlePlugin)
    implementation(libs.androidJunit5.gradlePlugin)
}

gradlePlugin {
    plugins {
        register("androidLibrary") {
            id = "kyuri.android.library"
            implementationClass = "AndroidLibraryConventionPlugin"
        }
        register("androidApplication") {
            id = "kyuri.android.application"
            implementationClass = "AndroidApplicationConventionPlugin"
        }
        register("coverage") {
            id = "kyuri.coverage"
            implementationClass = "CoverageConventionPlugin"
        }
        register("quality") {
            id = "kyuri.quality"
            implementationClass = "QualityConventionPlugin"
        }
    }
}
