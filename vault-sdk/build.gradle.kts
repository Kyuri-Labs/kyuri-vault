plugins {
    id("kyuri.android.library")
    id("kyuri.quality")
}

android {
    namespace = "com.kyuri.vault"
}

dependencies {
    api(libs.kotlinx.coroutines.core)
}
