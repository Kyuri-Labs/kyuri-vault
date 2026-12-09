plugins {
    id("kyuri.android.library")
    id("kyuri.quality")
}

android {
    namespace = "com.kyuri.vault.r8test"

    buildTypes {
        debug {
            androidTest {
                enableMinification = true
            }
            testProguardFiles("r8-test-rules.pro")
            (this as com.android.build.gradle.internal.dsl.BuildType).isDebuggable = false
        }
    }
}

dependencies {
    androidTestImplementation(project(":vault-sdk"))
    // Compile-time only: the SupportSQLiteOpenHelper types of the SDK internals the test calls.
    androidTestImplementation(libs.androidx.sqlite)
}

// Kotlin friend-module access to the internal declarations of :vault-sdk (design D1).
val sdkCompileJar = project(":vault-sdk").layout.buildDirectory
    .file("intermediates/compile_library_classes_jar/debug/bundleLibCompileToJarDebug/classes.jar")

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>()
    .matching { it.name == "compileDebugAndroidTestKotlin" }
    .configureEach {
        compilerOptions.freeCompilerArgs.add(sdkCompileJar.map { "-Xfriend-paths=${it.asFile.absolutePath}" })
    }

// Test-only module with no main sources and no public API: there is no ABI to validate.
tasks.matching { it.name == "checkKotlinAbi" }.configureEach { enabled = false }

// Design D1: the test rules may keep test code only, so the SDK's consumer rules are what is proven.
val checkR8TestRules by tasks.registering(CheckR8TestRulesTask::class) {
    group = "verification"
    description = "Fails if r8-test-rules.pro keeps anything but test classes and test frameworks."
    rulesFile.set(layout.projectDirectory.file("r8-test-rules.pro"))
    allowedPackages.set(listOf("com.kyuri.vault.r8test", "org.junit", "junit", "androidx.test"))
}
tasks.matching { it.name == "check" }.configureEach { dependsOn(checkR8TestRules) }
