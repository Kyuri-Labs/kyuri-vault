plugins {
    id("kyuri.android.application")
    id("kyuri.quality")
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.kyuri.vault.app"

    defaultConfig {
        applicationId = "com.kyuri.vault"
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            // R8 with the SDK's consumer rules; no signing config on purpose (change 5), so
            // assembleRelease yields an unsigned APK.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
}

dependencies {
    implementation(project(":vault-sdk"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
