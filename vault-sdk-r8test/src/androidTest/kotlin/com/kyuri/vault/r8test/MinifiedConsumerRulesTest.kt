package com.kyuri.vault.r8test

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.crypto.AesGcm
import com.kyuri.vault.internal.crypto.Argon2Kdf
import com.kyuri.vault.internal.storage.RawDatabaseKey
import com.kyuri.vault.internal.storage.SqlCipherFactory
import com.kyuri.vault.policy.KdfParams
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.SecureRandom

/**
 * Proves, on R8-minified code, that `vault-sdk/consumer-rules.pro` alone keeps the JNI bindings of argon2kt and
 * SQLCipher working (design D1). `r8-test-rules.pro` keeps only test classes and frameworks.
 */
@RunWith(AndroidJUnit4::class)
class MinifiedConsumerRulesTest {
    // The production dispatchers: the test calls the same code path the SDK uses.
    private val dispatchers = VaultDispatchers.Platform

    private fun hex(text: String): ByteArray =
        ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // Reference vector: P-H-C/phc-winner-argon2 src/test.c line 242, "Argon2id version number: 13":
    // password "password", salt "somesalt", t = 2, m = 256 KiB, p = 1, 32-byte output.
    @Test
    fun argon2idReferenceVectorMatchesThroughTheNativeLibrary() {
        val pin = "password".toCharArray()
        val result = runBlocking {
            Argon2Kdf(dispatchers).derive(pin, "somesalt".toByteArray(), KdfParams(256, 2, 1))
        }
        val hash = (result as VaultResult.Success).value
        assertArrayEquals(hex("9dfeb910e80bad0311fee20f9c0e2b12c17987b4cac90c2ef54d5b3021c68bfe"), hash)
        hash.fill(0)
    }

    // NIST CAVP gcmEncryptExtIV256.rsp, section [Keylen = 256] [IVlen = 96] [PTlen = 128] [AADlen = 128]
    // [Taglen = 128], Count = 0 (file line 5301 onwards in vault-sdk/src/test/resources/vectors).
    private val gcmKey = hex("92e11dcdaa866f5ce790fd24501f92509aacf4cb8b1339d50c9c1240935dd08b")
    private val gcmIv = hex("ac93a1a6145299bde902f21a")
    private val gcmPlaintext = hex("2d71bcfa914e4ac045b2aa60955fad24")
    private val gcmAad = hex("1e0889016f67601c8ebea4943bc23ad6")
    private val gcmSealed = gcmIv +
        hex("8995ae2e6df3dbf96fac7b7137bae67f") + // CT
        hex("eca5aa77d51d4a0a14d9c51e1da474ab") // Tag

    @Test
    fun aesGcmDecryptsTheNistVector() {
        val result = AesGcm().decrypt(gcmKey, gcmSealed, gcmAad)
        assertArrayEquals(gcmPlaintext, (result as VaultResult.Success).value)
    }

    @Test
    fun aesGcmEncryptsTheNistVectorWithTheReplayedIv() {
        val fixedIv = object : SecureRandom() {
            override fun nextBytes(bytes: ByteArray) {
                gcmIv.copyInto(bytes)
            }
        }
        assertArrayEquals(gcmSealed, AesGcm(fixedIv).encrypt(gcmKey, gcmPlaintext, gcmAad))
    }

    @Test
    fun sqlCipherOpensWithARawKeyAndRoundTripsARow() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "r8test.db")
        for (suffix in listOf("", "-journal", "-wal", "-shm")) File(file.path + suffix).delete()
        val schema = object : SupportSQLiteOpenHelper.Callback(1) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY, body TEXT NOT NULL)")
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val rawKey = RawDatabaseKey.from(ByteArray(RawDatabaseKey.KEY_LENGTH) { (it * 7 + 3).toByte() })
        val database = runBlocking { SqlCipherFactory(dispatchers).open(context, file, rawKey, schema) }
        val opened = (database as VaultResult.Success).value
        try {
            opened.database.execSQL("INSERT INTO notes (id, body) VALUES (1, 'minified row')")
            opened.database.query("SELECT body FROM notes WHERE id = 1").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("minified row", cursor.getString(0))
            }
        } finally {
            opened.close()
            for (suffix in listOf("", "-journal", "-wal", "-shm")) File(file.path + suffix).delete()
        }
    }

    // The name is assembled at runtime so that R8 cannot rewrite the string literal.
    @Test
    fun sdkInternalClassNamesAreObfuscated() {
        for (simple in listOf("crypto.Argon2Kdf", "storage.SqlCipherFactory")) {
            val name = listOf("com.kyuri.vault.internal", simple).joinToString(".")
            try {
                Class.forName(name)
                fail("SDK class name survived: R8 was not applied to the SDK ($simple)")
            } catch (_: ClassNotFoundException) {
                // Expected: the class was renamed by R8.
            }
        }
    }
}
