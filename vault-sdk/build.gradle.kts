plugins {
    id("kyuri.android.library")
    id("kyuri.quality")
    id("kyuri.coverage")
}

android {
    namespace = "com.kyuri.vault"

    defaultConfig {
        // Keep rules for argon2kt and SQLCipher JNI, applied to every minified consumer (design D2).
        consumerProguardFiles("consumer-rules.pro")
    }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    implementation(libs.argon2kt)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)
    implementation(libs.androidx.lifecycle.process)
    // Test-only cross-check of Argon2id (design D11); checkForbiddenDependencies fails if it leaks.
    androidTestImplementation(libs.bouncycastle.bcprov)
}
