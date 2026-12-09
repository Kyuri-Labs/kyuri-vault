# Consumer R8/ProGuard rules of :vault-sdk. They travel inside the AAR and apply to every app
# that minifies with the SDK. The SDK owns them: the app's own proguard-rules.pro must not name
# SDK, argon2kt or SQLCipher classes (design D2).
#
# Rules marked "deliberate duplicate" repeat what the library AAR already ships (or what its
# @androidx.annotation.Keep annotations imply). They are kept on purpose: if a future library
# release drops its rule or the annotation stops reaching the app, the SDK stays correct.

# ---------------------------------------------------------------------------------------------
# argon2kt 1.6.0 (libargon2jni.so). The AAR ships NO consumer rules; it relies on
# @androidx.annotation.Keep, whose effect depends on androidx.annotation rules reaching the app.
# Obfuscated or removed names would make the JNI binding fail at runtime (UnsatisfiedLinkError or
# a NoSuchFieldError that aborts the process), so the surface is kept explicitly.
# ---------------------------------------------------------------------------------------------

# Native methods nativeArgon2Hash and nativeArgon2Verify are bound by name through
# Java_com_lambdapioneer_argon2kt_Argon2Jni_* exports (RegisterNatives is not used), so class and
# method names must survive. Called by Argon2Jni.argon2Hash / argon2Verify.
-keep class com.lambdapioneer.argon2kt.Argon2Jni {
    native <methods>;
}

# Argon2JniVerification.verifyJniByAddingOne is bound the same way
# (Java_com_lambdapioneer_argon2kt_Argon2JniVerification_*) and called by assertJniWorking(),
# the library's JNI self-check.
-keep class com.lambdapioneer.argon2kt.Argon2JniVerification {
    native <methods>;
}

# libargon2jni.so does FindClass("com/lambdapioneer/argon2kt/ByteBufferTarget") and GetFieldID
# for the field "byteBuffer" (java.nio.ByteBuffer) to hand the raw hash and encoded output back
# from nativeArgon2Hash (its last two parameters are ByteBufferTarget). Renaming or removing the
# class or the field would break every hash. The descriptor classes (Argon2Jni signature uses
# ByteBufferTarget) must keep their names too.
-keep,includedescriptorclasses class com.lambdapioneer.argon2kt.ByteBufferTarget {
    private java.nio.ByteBuffer byteBuffer;
}

# ---------------------------------------------------------------------------------------------
# sqlcipher-android 4.21.0 (libsqlcipher.so). The AAR ships consumer rules (proguard.txt); the
# three rules below are a deliberate duplicate of them.
# ---------------------------------------------------------------------------------------------

# libsqlcipher.so resolves, with FindClass/GetMethodID/GetFieldID, net/zetetic/database/
# {CursorWindow, sqlcipher/SQLiteConnection, SQLiteCustomFunction, SQLiteDebug,
# SQLiteDebug$PagerStats, SQLiteGlobal, SQLiteNotADatabaseException} and calls back into them,
# and the Java side declares many native methods. Whole package kept with member names, as the
# AAR does. Deliberate duplicate.
-keep,includedescriptorclasses class net.zetetic.database.** { *; }
-keep,includedescriptorclasses interface net.zetetic.database.** { *; }

# Native methods of the SQLCipher classes are bound by name (Java_net_zetetic_database_*), so
# their names must not be shrunk or renamed. Deliberate duplicate.
-keepclasseswithmembernames class net.zetetic.database.** {
    native <methods>;
}

# Optional Android APIs referenced by SQLCipher only on some API levels. Deliberate duplicate.
-dontwarn net.zetetic.database.**

# ---------------------------------------------------------------------------------------------
# Logging
# ---------------------------------------------------------------------------------------------

# The SDK does not log (CLAUDE.md), but dependencies might. R8 treats these calls as side-effect
# free and removes them in release builds, so a dependency cannot leak data through logcat.
# Caveat: arguments that are themselves computed (string building) are removed only when R8 can
# prove them unused.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static int println(...);
    public static boolean isLoggable(...);
}
