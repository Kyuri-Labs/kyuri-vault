plugins {
    id("kyuri.android.library")
    id("kyuri.quality")
    id("kyuri.coverage")
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "com.kyuri.vault"

    defaultConfig {
        // Keep rules for argon2kt and SQLCipher JNI, applied to every minified consumer (design D2).
        consumerProguardFiles("consumer-rules.pro")
    }
}

// Room exports its schema here; the files are committed and checked by the schema and migration tests.
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    implementation(libs.argon2kt)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.lifecycle.process)
    androidTestImplementation(libs.androidx.room.testing)
    // Test-only cross-check of Argon2id (design D11); checkForbiddenDependencies fails if it leaks.
    androidTestImplementation(libs.bouncycastle.bcprov)
}
