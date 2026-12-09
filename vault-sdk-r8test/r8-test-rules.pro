# Rule (design D1): this file may only keep test classes and test frameworks. It must never
# keep, or name, a class of :vault-sdk or of its dependencies (argon2kt, SQLCipher). The SDK's own
# consumer-rules.pro must be enough for the minified tests to pass. `checkR8TestRules` enforces this.

# The instrumentation runner finds the test classes and their @Test methods by name.
-keep class com.kyuri.vault.r8test.** { *; }

# JUnit 4 and the AndroidX test runner use reflection on test classes, runners and rules.
-keep class org.junit.** { *; }
-keep class junit.** { *; }
-keep class androidx.test.** { *; }

# The runner reads @RunWith, @Test and friends at runtime.
-keepattributes *Annotation*

# Referenced by test-framework dependencies only; not present at runtime.
-dontwarn com.google.errorprone.annotations.**
