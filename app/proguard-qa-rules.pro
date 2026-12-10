# Used by the qa build type only (design D14); release never sees it. One entry per runtime library that the test
# runner shares with the app under test: R8 would remove what the app does not use, and the test APK relies on the
# app's copy. None of these is code under test. `checkR8QaRules` accepts exactly these rules.

# androidx.test.runner loads androidx.tracing.Trace at startup. The app does not use it.
-keep class androidx.tracing.** { *; }

# The Kotlin standard library is runtime shared with the test runner (androidx.test needs kotlin.LazyKt at startup,
# which R8 removes from the app). The app, the SDK, argon2kt and SQLCipher stay minified with only their own
# consumer rules; MinifiedSmokeTest still proves it with Class.forName of an SDK internal.
-keep class kotlin.** { *; }
