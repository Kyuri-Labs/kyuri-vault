plugins {
    id("kyuri.android.application")
    id("kyuri.quality")
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.kyuri.vault.app"

    defaultConfig {
        applicationId = "com.kyuri.vault"
        versionCode = 1
        versionName = "0.1.0"
        // UiAutomator locators (design D14): test tags become resource ids in the qa build type only.
        resValue("bool", "kyuri_test_tags_as_resource_id", "false")
        // With -Pkyuri.minifiedTests=true the qa run executes the minified smoke test only.
        if (providers.gradleProperty("kyuri.minifiedTests").orNull == "true") {
            testInstrumentationRunnerArguments["class"] = "com.kyuri.vault.app.smoke.MinifiedSmokeTest"
        }
    }

    buildFeatures {
        resValues = true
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
        // Tests-only build type (design D14): minified like release, but debug-signed, never published (see
        // checkNoQaPublication). The androidTest APK is minified against its mapping.
        create("qa") {
            initWith(getByName("release"))
            isDebuggable = false
            matchingFallbacks += "release"
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".qa"
            resValue("bool", "kyuri_test_tags_as_resource_id", "true")
            versionNameSuffix = "-qa"
            // Appends to the release rules copied by initWith; used by qa only, release does not get it.
            proguardFiles("proguard-qa-rules.pro")
            // Test classes and test frameworks only; checkR8TestRules enforces it.
            testProguardFiles("proguard-test-rules.pro")
        }
    }

    // -Pkyuri.minifiedTests=true runs the instrumented tests against the minified qa build; the default stays debug.
    if (providers.gradleProperty("kyuri.minifiedTests").orNull == "true") {
        testBuildType = "qa"
    }
}

dependencies {
    implementation(project(":vault-sdk"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.serialization.core)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
}

// Design D14: the test rules may keep test code only, so the app's own rules and the SDK's consumer rules are
// what the minified smoke test proves.
val checkR8TestRules by tasks.registering(CheckR8TestRulesTask::class) {
    group = "verification"
    description = "Fails if proguard-test-rules.pro keeps anything but test classes and test frameworks."
    rulesFile.set(layout.projectDirectory.file("proguard-test-rules.pro"))
    allowedPackages.set(listOf("com.kyuri.vault.app.smoke", "org.junit", "junit", "androidx.test"))
}
// Design D14: the only keep rules for non-test classes; exactly the listed runtime shared with the test runner.
val checkR8QaRules by tasks.registering(CheckR8TestRulesTask::class) {
    group = "verification"
    description = "Fails unless proguard-qa-rules.pro holds exactly the listed test-runtime rules."
    rulesFile.set(layout.projectDirectory.file("proguard-qa-rules.pro"))
    allowedPackages.set(listOf("androidx.tracing", "kotlin"))
    exactKeepPatterns.set(listOf("androidx.tracing.**", "kotlin.**"))
}
// checkR8TestRules (the name CI runs) covers both rules files.
checkR8TestRules.configure { dependsOn(checkR8QaRules) }
tasks.named("check") { dependsOn(checkR8TestRules) }
