# Rules for the minified androidTest APK (build type qa, design D14). They may only keep test classes and
# test frameworks; never a class of :app, :vault-sdk or their libraries. `checkR8TestRules` enforces this.

# The instrumentation runner finds the test classes and their @Test methods by name.
-keep class com.kyuri.vault.app.smoke.** { *; }

# JUnit 4 and the AndroidX test runner use reflection on test classes, runners and rules.
-keep class org.junit.** { *; }
-keep class junit.** { *; }
-keep class androidx.test.** { *; }

# The runner reads @RunWith, @Test and friends at runtime.
-keepattributes *Annotation*

# Referenced by test-framework dependencies only; not present at runtime.
-dontwarn com.google.errorprone.annotations.**
