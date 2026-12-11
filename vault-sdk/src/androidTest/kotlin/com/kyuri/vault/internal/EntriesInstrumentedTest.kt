package com.kyuri.vault.internal

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.entries.CardExpiry
import com.kyuri.vault.entries.DraftField
import com.kyuri.vault.entries.EntryDetail
import com.kyuri.vault.entries.EntryDraft
import com.kyuri.vault.entries.EntryId
import com.kyuri.vault.entries.EntryQuery
import com.kyuri.vault.entries.EntrySubtitle
import com.kyuri.vault.entries.EntrySummary
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.SecretField
import com.kyuri.vault.entries.SecretRef
import com.kyuri.vault.entries.ValidationError
import com.kyuri.vault.entries.WifiSecurity
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.crypto.FieldCipher
import com.kyuri.vault.internal.entries.InvalidTextException
import com.kyuri.vault.internal.entries.decodeUtf8
import com.kyuri.vault.internal.entries.insertDraft
import com.kyuri.vault.internal.keys.VaultKeyHolder
import com.kyuri.vault.internal.storage.EntryEntity
import com.kyuri.vault.internal.storage.WifiDetailsEntity
import com.kyuri.vault.secrets.SecretValue
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Duration.Companion.seconds

/**
 * The entry operations of change `entries-core` over the real Room database and `sqlcipher-android`: the write path
 * (design D5), the read path without decryption (D6), the observed list, and the plaintext scan of the database file.
 */
@RunWith(AndroidJUnit4::class)
class EntriesInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var fixture: EntriesFixture
    private val repository get() = fixture.repository
    private val cpu = VaultDispatchers.Platform.default

    @Before
    fun setUp() {
        fixture = EntriesFixture(context, "entries-test")
        fixture.unlock()
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    private fun secret(text: String) = SecretValue.wrap(text.toCharArray())

    private fun login(name: String = "Mail", username: String? = "ana", password: String = "p4ss") =
        EntryDraft.Login(name, username, secret(password))

    private fun card(
        name: String = "Visa",
        holder: String = "Ana Pérez",
        number: String = "4111 1111 1111 1111",
        expiry: String = "07/29",
        cvv: String = "123",
    ) = EntryDraft.Card(name, holder, secret(number), expiry, secret(cvv))

    private fun note(title: String = "Diary", content: String = "dear diary") = EntryDraft.Note(title, secret(content))

    private suspend fun create(draft: EntryDraft): EntryId =
        draft.use { (repository.create(it) as VaultResult.Success).value }

    private suspend fun blob(table: String, column: String, id: EntryId): ByteArray? =
        fixture.sql { db ->
            db.query("SELECT $column FROM $table WHERE entry_id = ?", arrayOf(id.value)).use {
                assertTrue(it.moveToFirst())
                if (it.isNull(0)) null else it.getBlob(0)
            }
        }

    private fun assertBlobShape(blob: ByteArray, plaintextLength: Int) {
        assertEquals("ver + IV + ciphertext + tag", 1 + 12 + plaintextLength + 16, blob.size)
        assertEquals(0x01.toByte(), blob[0])
    }

    private fun assertDecrypts(id: EntryId, column: String, blob: ByteArray, expected: String) {
        val plain = (fixture.fieldCipher().decrypt(id.value, column, blob) as VaultResult.Success).value
        assertArrayEquals(expected.toByteArray(Charsets.UTF_8), plain)
    }

    // --- Round trips ---

    @Test
    fun aLoginRoundTripsItsNonSecretFieldsAndEncryptsThePassword() = runBlocking {
        val before = System.currentTimeMillis()

        val id = create(login(name = "  GitHub  ", username = "ana", password = "pässw0rd"))

        val detail = (repository.getDetail(id) as VaultResult.Success).value as EntryDetail.Login
        assertEquals("GitHub", detail.name)
        assertEquals("ana", detail.username)
        assertEquals(SecretRef(id, SecretField.LOGIN_PASSWORD), detail.password)
        assertEquals(detail.createdAt, detail.updatedAt)
        assertTrue(detail.createdAt.toEpochMilliseconds() in before..System.currentTimeMillis())
        val stored = blob("login_details", "password_enc", id)!!
        assertBlobShape(stored, "pässw0rd".toByteArray().size)
        assertDecrypts(id, "password_enc", stored, "pässw0rd")
    }

    @Test
    fun theIdIsAUuidV4() = runBlocking {
        val id = create(login()).value

        assertTrue(id, Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(id))
    }

    @Test
    fun aLoginWithoutAUsernameStoresNullAndListsFirstWithNoSubtitle() = runBlocking {
        create(login(name = "Old", username = "x"))
        val id = create(login(name = "  New  ", username = ""))

        val isNull = fixture.sql { db ->
            db.query("SELECT username FROM login_details WHERE entry_id = ?", arrayOf(id.value)).use {
                it.moveToFirst()
                it.isNull(0)
            }
        }
        val first = repository.lists().first().first()

        assertTrue("an empty username is NULL", isNull)
        assertEquals("New", first.name)
        assertEquals(null, first.subtitle)
        assertEquals(null, ((repository.getDetail(id) as VaultResult.Success).value as EntryDetail.Login).username)
    }

    @Test
    fun aCardRoundTripsAndEncryptsTheNumberAndTheCvv() = runBlocking {
        val id = create(card(name = " Visa ", holder = "  Ana Pérez ", number = "4111-1111 1111-1111"))

        val detail = (repository.getDetail(id) as VaultResult.Success).value as EntryDetail.Card
        assertEquals("Visa", detail.name)
        assertEquals("Ana Pérez", detail.holder)
        assertEquals("1111", detail.last4)
        assertEquals(CardExpiry(7, 2029), detail.expiry)
        assertEquals(SecretRef(id, SecretField.CARD_NUMBER), detail.number)
        assertEquals(SecretRef(id, SecretField.CARD_CVV), detail.cvv)
        val number = blob("card_details", "card_number_enc", id)!!
        val cvv = blob("card_details", "cvv_enc", id)!!
        assertBlobShape(number, 16)
        assertBlobShape(cvv, 3)
        assertDecrypts(id, "card_number_enc", number, "4111111111111111")
        assertDecrypts(id, "cvv_enc", cvv, "123")
        assertEquals(EntrySubtitle.CardLast4("1111"), repository.lists().first().single().subtitle)
    }

    @Test
    fun aWifiRoundTripsAndAnOpenNetworkStoresNoPassword() = runBlocking {
        val wpa = create(EntryDraft.Wifi("Home", WifiSecurity.WPA3, secret("correct horse")))
        val open = create(EntryDraft.Wifi("Cafe", WifiSecurity.OPEN, secret("ignored")))

        val wpaDetail = (repository.getDetail(wpa) as VaultResult.Success).value as EntryDetail.Wifi
        val openDetail = (repository.getDetail(open) as VaultResult.Success).value as EntryDetail.Wifi
        assertEquals(WifiSecurity.WPA3, wpaDetail.security)
        assertEquals(SecretRef(wpa, SecretField.WIFI_PASSWORD), wpaDetail.password)
        assertEquals(WifiSecurity.OPEN, openDetail.security)
        assertEquals(null, openDetail.password)
        assertDecrypts(wpa, "password_enc", blob("wifi_details", "password_enc", wpa)!!, "correct horse")
        assertEquals(null, blob("wifi_details", "password_enc", open))
    }

    @Test
    fun aNoteRoundTripsAndOnlyItsTitleIsListed() = runBlocking {
        val text = "ñandú 😀 日本語 ".repeat(50)
        val id = create(note(title = " Diary ", content = text))

        val detail = (repository.getDetail(id) as VaultResult.Success).value as EntryDetail.Note
        assertEquals("Diary", detail.name)
        assertEquals(SecretRef(id, SecretField.NOTE_CONTENT), detail.content)
        val stored = blob("note_details", "content_enc", id)!!
        assertBlobShape(stored, text.toByteArray(Charsets.UTF_8).size)
        assertDecrypts(id, "content_enc", stored, text)
        val summary = repository.lists().first().single()
        assertEquals("Diary", summary.name)
        assertEquals(null, summary.subtitle)
    }

    @Test
    fun theIvsDifferBetweenEntriesEvenForTheSamePassword() = runBlocking {
        val ids = (1..25).map { create(login(name = "n$it", password = "same password")) }

        val blobs = ids.map { blob("login_details", "password_enc", it)!! }

        assertEquals(25, blobs.map { it.copyOfRange(1, 13).toList() }.toSet().size)
        assertEquals(25, blobs.map { it.toList() }.toSet().size)
    }

    @Test
    fun theDraftIsBorrowedAndStaysOpenAfterCreate() = runBlocking {
        val draft = login(password = "borrowed")

        assertTrue(repository.create(draft) is VaultResult.Success)

        draft.password.useChars { assertEquals("borrowed", String(it)) }
        draft.close()
    }

    // --- Validation first ---

    @Test
    fun anInvalidDraftReturnsTheReportAndWritesNothing() = runBlocking {
        val draft = login(name = " ", password = "")

        val result = repository.create(draft)

        val error = (result as VaultResult.Failure).error as VaultError.Validation
        assertEquals(
            listOf(
                DraftField.NAME to ValidationError.NameRequired,
                DraftField.PASSWORD to ValidationError.PasswordRequired,
            ),
            error.report.errors.map { it.field to it.error },
        )
        assertEquals(0L, fixture.count("entries"))
        draft.close()
    }

    // --- Atomicity and failures ---

    @Test
    fun aFailingDetailInsertLeavesNoEntryRow() = runBlocking {
        val result =
            repository.withStorage { storage ->
                val entry = EntryEntity("e1", EntryType.WIFI, "Cafe", 1, 1)
                // An open network with a password breaks a database rule, after the entries row was inserted.
                assertThrows(SQLiteConstraintException::class.java) {
                    runBlocking {
                        storage.entries.insertWifi(entry, WifiDetailsEntity("e1", WifiSecurity.OPEN, byteArrayOf(1)))
                    }
                }
                VaultResult.Success(Unit)
            }

        assertEquals(VaultResult.Success(Unit), result)
        assertEquals(0L, fixture.count("entries"))
        assertEquals(0L, fixture.count("wifi_details"))
    }

    @Test
    fun aFullDiskOnSaveIsDiskFullAndWritesNothing() = runBlocking {
        create(login(name = "first"))
        val pages = fixture.sql { db -> db.query("PRAGMA page_count").use { it.moveToFirst(); it.getLong(0) } }
        fixture.sql { db -> db.query("PRAGMA max_page_count = $pages").use { it.moveToFirst() } }
        val big = note(title = "Big", content = "x".repeat(60_000))

        val result = repository.create(big)

        big.close()
        assertEquals(VaultResult.Failure(VaultError.Storage(StorageProblem.DISK_FULL)), result)
        fixture.sql { db -> db.query("PRAGMA max_page_count = 1073741823").use { it.moveToFirst() } }
        assertEquals(listOf(1L, 1L, 0L), listOf("entries", "login_details", "note_details").map { fixture.count(it) })
        // The database still works once there is room.
        assertTrue(repository.create(note()) is VaultResult.Success)
    }

    @Test
    fun deleteCascadesAndAnUnknownIdIsNotFound() = runBlocking {
        val id = create(card())
        val other = create(login())

        assertEquals(VaultResult.Success(Unit), repository.delete(id))

        assertEquals(0L, fixture.count("card_details"))
        assertEquals(1L, fixture.count("entries"))
        assertEquals(VaultResult.Failure(VaultError.NotFound), repository.getDetail(id))
        assertEquals(VaultResult.Failure(VaultError.NotFound), repository.delete(id))
        assertEquals(VaultResult.Failure(VaultError.NotFound), repository.delete(EntryId("never-existed")))
        assertTrue(repository.getDetail(other) is VaultResult.Success)
    }

    // --- Locked ---

    @Test
    fun operationsWhileLockedReturnLockedAndNeverOpenTheDatabase() = runBlocking {
        fixture.lock()
        val draft = login()

        assertEquals(VaultResult.Failure(VaultError.Locked), repository.create(draft))
        assertEquals(VaultResult.Failure(VaultError.Locked), repository.getDetail(EntryId("x")))
        assertEquals(VaultResult.Failure(VaultError.Locked), repository.delete(EntryId("x")))
        assertFalse("the database file was not even created", fixture.file.exists())
        draft.close()
    }

    @Test
    fun aLockAfterTheCommitStillReturnsLockedAndTheEntryIsStoredWhole() = runBlocking {
        val result =
            repository.withStorage { storage ->
                storage.entries.insertLogin(
                    EntryEntity("e1", EntryType.LOGIN, "Mail", 1, 1),
                    com.kyuri.vault.internal.storage.LoginDetailsEntity("e1", null, byteArrayOf(1)),
                )
                fixture.host.lock { fixture.state.value = EntriesFixture.LOCKED }
                VaultResult.Success(Unit)
            }
        fixture.host.awaitStorageClosed()

        assertEquals(VaultResult.Failure(VaultError.Locked), result)
        assertEquals(listOf(1L, 1L), fixture.rowCounts("entries", "login_details"))
    }

    @Test
    fun aLockRacingCreateLeavesEitherTheWholeEntryOrNothing() = runBlocking {
        var succeeded = 0
        repeat(25) { round ->
            fixture.unlock()
            val draft = login(name = "race $round", password = "race-password")
            val outcome = async(cpu) { repository.create(draft) }
            delay((round % 5).toLong())
            fixture.lock()
            val result = withTimeout(20.seconds) { outcome.await() }
            draft.close()

            when (result) {
                is VaultResult.Success -> succeeded++
                is VaultResult.Failure -> assertEquals(VaultError.Locked, result.error)
            }
        }

        val (entries, logins) = fixture.rowCounts("entries", "login_details")
        assertEquals("every entry has its detail", entries, logins)
        assertTrue("an entry reported as created exists: $succeeded of $entries", entries >= succeeded)
    }

    // --- Plaintext scan ---

    private val markers =
        listOf(
            "Zq9-plaintext-PASSWORD-marker-48151623",
            "NOTE-marker-ñandú-4815162342-secret-text",
            "wifi-marker-pass-77x",
            "4111111111111111",
            "name-marker-in-the-open-9917",
        )

    private fun containsAny(file: File): List<String> {
        if (!file.exists()) return emptyList()
        val bytes = file.readBytes()
        return markers.filter { marker ->
            listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE).any {
                indexOf(bytes, marker.toByteArray(it)) >= 0
            }
        }
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (start in 0..haystack.size - needle.size) {
            for (offset in needle.indices) if (haystack[start + offset] != needle[offset]) continue@outer
            return start
        }
        return -1
    }

    @Test
    fun theScanFindsAMarkerInAPlainDatabaseSoItCanBeTrusted() {
        val plain = File(context.cacheDir, "plain-control.db").also { it.delete() }
        val db = SQLiteDatabase.openOrCreateDatabase(plain, null)
        db.execSQL("CREATE TABLE t(a TEXT)")
        db.execSQL("INSERT INTO t VALUES('${markers[0]}')")
        db.close()

        assertEquals(listOf(markers[0]), containsAny(plain))
        plain.delete()
    }

    @Test
    fun noSecretNorNoteTextAppearsInTheDatabaseFileOrItsWal() = runBlocking {
        create(login(name = "name-marker-in-the-open-9917", password = markers[0]))
        create(note(title = "n", content = markers[1]))
        create(EntryDraft.Wifi("w", WifiSecurity.WPA2, secret(markers[2])))
        create(card(number = markers[3]))
        create(login(name = "x", password = "p".repeat(2000).take(1024)))

        assertEquals("while the vault is open", emptyList<String>(), containsAny(fixture.file) + containsAny(wal()))

        // The field layer alone also hides the secrets: the blobs hold no marker, even inside the open database.
        val blobs = fixture.sql { db ->
            db.query("SELECT password_enc FROM login_details UNION ALL SELECT content_enc FROM note_details").use {
                buildList { while (it.moveToNext()) add(it.getBlob(0)) }
            }
        }
        val leaked = { blob: ByteArray -> markers.take(2).any { indexOf(blob, it.toByteArray()) >= 0 } }
        assertTrue(blobs.none(leaked))

        fixture.lock()
        assertEquals("after the lock", emptyList<String>(), containsAny(fixture.file) + containsAny(wal()))
        val header = ByteArray(16).also { fixture.file.inputStream().use { input -> input.read(it) } }
        assertFalse(String(header, Charsets.ISO_8859_1) == "SQLite format 3\u0000")
    }

    private fun wal() = File(fixture.file.path + "-wal")

    // --- No decryption on the read path ---

    @Test
    fun listingSearchingAndReadingADetailNeverUseTheFieldCipher() = runBlocking {
        fixture.close()
        // Any use of this cipher, to encrypt or decrypt, throws: the key holder is already released.
        val tripwire = { _: VaultKeyHolder -> FieldCipher(VaultKeyHolder(ByteArray(32)).also { it.release() }) }
        fixture = EntriesFixture(context, "entries-tripwire", tripwire)
        fixture.unlock()
        val ids = seedRowsWithoutEncryption()

        assertTrue(
            "the tripwire is wired: a decrypt through the session fails",
            fixture.repository.withStorage {
                val blob = ByteArray(40) { i -> if (i == 0) 1 else 0 }
                VaultResult.Success(it.fields.decrypt("e1", "password_enc", blob))
            }
                is VaultResult.Failure,
        )

        val all = fixture.repository.lists().first()
        assertEquals(4, all.size)
        assertEquals(1, fixture.repository.lists(EntryQuery("nandu")).first().size)
        assertEquals(1, fixture.repository.lists(EntryQuery(type = EntryType.CARD)).first().size)
        ids.forEach { assertTrue(it, fixture.repository.getDetail(EntryId(it)) is VaultResult.Success) }
    }

    private suspend fun seedRowsWithoutEncryption(): List<String> {
        fixture.sql { db ->
            db.execSQL(
                "INSERT INTO entries VALUES('l','LOGIN','Ñandú',1,1),('c','CARD','Visa',1,2),"  +
                    "('w','WIFI','Home',1,3),('n','NOTE','Diary',1,4)",
            )
            db.execSQL("INSERT INTO login_details VALUES('l','ana',x'01')")
            db.execSQL("INSERT INTO card_details VALUES('c','Ana',x'01','1234',12,2030,x'01')")
            db.execSQL("INSERT INTO wifi_details VALUES('w','WPA2',x'01')")
            db.execSQL("INSERT INTO note_details VALUES('n',x'01')")
        }
        return listOf("l", "c", "w", "n")
    }

    // --- Detail ---

    @Test
    fun aCardIsExpiredFromTheMonthAfterItsExpiryMonth() = runBlocking {
        val id = create(card(expiry = "11/26"))
        val current = create(card(expiry = "12/2026"))

        fixture.month = java.time.YearMonth.of(2026, 12)
        val expired = (repository.getDetail(id) as VaultResult.Success).value as EntryDetail.Card
        val valid = (repository.getDetail(current) as VaultResult.Success).value as EntryDetail.Card
        fixture.month = java.time.YearMonth.of(2027, 1)
        val nowExpired = (repository.getDetail(current) as VaultResult.Success).value as EntryDetail.Card

        assertTrue(expired.isExpired)
        assertFalse("still valid through the last day of its month", valid.isExpired)
        assertTrue(nowExpired.isExpired)
    }

    @Test
    fun anEntryWithoutItsDetailRowIsADatabaseErrorNotACrash() = runBlocking {
        fixture.sql { db -> db.execSQL("INSERT INTO entries VALUES('orphan','LOGIN','Orphan',1,1)") }

        assertEquals(
            VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE)),
            repository.getDetail(EntryId("orphan")),
        )
    }

    // --- Observed list ---

    @Test
    fun theListIsNewestChangeFirstAndFollowsTheDatabase() = runBlocking {
        val older = create(login(name = "older"))
        create(login(name = "newer"))
        assertEquals(listOf("newer", "older"), repository.lists().first().map { it.name })

        val received = Channel<List<EntrySummary>>(Channel.UNLIMITED)
        val job = launch(cpu) { repository.lists().collect { received.send(it) } }
        withTimeout(10.seconds) { received.receive() }

        fixture.sql { db ->
            db.execSQL("UPDATE entries SET updated_at = updated_at + 100000 WHERE id = '${older.value}'")
        }

        var latest = withTimeout(10.seconds) { received.receive() }
        assertEquals("an edited entry moves to the top", listOf("older", "newer"), latest.map { it.name })
        create(login(name = "newest"))
        latest = withTimeout(10.seconds) { received.receive() }
        assertEquals(listOf("older", "newest", "newer"), latest.map { it.name })
        job.cancel()
    }

    @Test
    fun theObserverGetsAnEmptyListOnLockAndTheCurrentListAfterUnlock() = runBlocking {
        create(login(name = "kept"))
        val received = Channel<List<EntrySummary>>(Channel.UNLIMITED)
        val job = launch(cpu) { repository.lists().collect { received.send(it) } }
        assertEquals(listOf("kept"), withTimeout(10.seconds) { received.receive() }.map { it.name })

        fixture.lock()

        assertEquals(emptyList<EntrySummary>(), withTimeout(10.seconds) { received.receive() })
        assertFalse("no error, the observer is alive", job.isCompleted)
        assertTrue("the database is closed while locked", fixture.host.current == null)

        fixture.unlock()

        assertEquals(listOf("kept"), withTimeout(10.seconds) { received.receive() }.map { it.name })
        job.cancel()
    }

    @Test
    fun theSubtitleOfEveryTypeComesFromPlaintextColumns() = runBlocking {
        create(login(name = "L", username = "ana"))
        create(card(name = "C", number = "5500 0000 0000 0004"))
        create(EntryDraft.Wifi("W", WifiSecurity.WEP, secret("12345")))
        create(note(title = "N"))

        val byName = repository.lists().first().associateBy { it.name }

        assertEquals(EntrySubtitle.Username("ana"), byName.getValue("L").subtitle)
        assertEquals(EntrySubtitle.CardLast4("0004"), byName.getValue("C").subtitle)
        assertEquals(EntrySubtitle.Network(WifiSecurity.WEP), byName.getValue("W").subtitle)
        assertEquals(null, byName.getValue("N").subtitle)
        assertNotNull(byName.getValue("N").createdAt)
    }

    @Test
    fun searchIgnoresCaseAndDiacriticsAndDoesNotReadTheSubtitle() = runBlocking {
        create(login(name = "Ñandú", username = "Jose.Pérez"))
        create(login(name = "Café", username = null))
        create(card(name = "Visa", number = "5500 0000 0000 0004"))
        create(EntryDraft.Wifi("Home", WifiSecurity.WPA3, secret("password1")))
        create(login(name = "100% sure", username = null))

        fun names(query: EntryQuery) = runBlocking { repository.lists(query).first().map { it.name } }

        assertEquals(listOf("Ñandú"), names(EntryQuery("nandu")))
        assertEquals(listOf("Ñandú"), names(EntryQuery("ñ")))
        assertEquals(listOf("Café"), names(EntryQuery("CAFE")))
        assertEquals(listOf("Ñandú"), names(EntryQuery("PEREZ")))
        assertEquals(listOf("100% sure"), names(EntryQuery("%")))
        assertEquals(emptyList<String>(), names(EntryQuery("0004")))
        assertEquals(emptyList<String>(), names(EntryQuery("WPA3")))
        assertEquals(listOf("Visa"), names(EntryQuery(type = EntryType.CARD)))
        assertEquals(emptyList<String>(), names(EntryQuery("cafe", EntryType.CARD)))
    }

    @Test
    fun anEmptyVaultAndASearchWithNoMatchListNothing() = runBlocking {
        assertEquals(emptyList<EntrySummary>(), repository.lists().first())

        create(login(name = "Mail"))

        assertEquals(emptyList<EntrySummary>(), repository.lists(EntryQuery("zzz")).first())
        assertEquals(1, repository.lists().first().size)
    }

    @Test
    fun whileLockedTheObservedListIsEmptyAndTheDatabaseIsNotRead() = runBlocking {
        fixture.lock()

        assertEquals(emptyList<EntrySummary>(), repository.lists().first())
        assertFalse("the database file was not created", fixture.file.exists())
    }

    // --- List read failures ---

    @Test
    fun aDatabaseThatCannotBeOpenedIsAFailureNotAnEmptyVaultAndTheNextUnlockTriesAgain() = runBlocking {
        create(login(name = "kept"))
        fixture.lock()
        val received = Channel<VaultResult<List<EntrySummary>>>(Channel.UNLIMITED)
        val job = launch(cpu) { repository.observeSummaries().collect { received.send(it) } }
        assertEquals(VaultResult.Success(emptyList<EntrySummary>()), withTimeout(10.seconds) { received.receive() })

        fixture.unlock(ByteArray(32) { (it + 77).toByte() })

        val failure = withTimeout(10.seconds) { received.receive() }
        assertEquals(VaultResult.Failure(VaultError.Storage(StorageProblem.DATABASE)), failure)
        assertFalse("the observer stays alive", job.isCompleted)
        fixture.lock()
        assertEquals(VaultResult.Success(emptyList<EntrySummary>()), withTimeout(10.seconds) { received.receive() })

        fixture.unlock()

        val retried = withTimeout(10.seconds) { received.receive() } as VaultResult.Success
        assertEquals(listOf("kept"), retried.value.map { it.name })
        job.cancel()
    }

    @Test
    fun lockingIsAnEmptySuccessNotAFailure() = runBlocking {
        create(login(name = "kept"))
        val received = Channel<VaultResult<List<EntrySummary>>>(Channel.UNLIMITED)
        val job = launch(cpu) { repository.observeSummaries().collect { received.send(it) } }
        assertEquals(1, ((withTimeout(10.seconds) { received.receive() }) as VaultResult.Success).value.size)

        fixture.lock()

        assertEquals(VaultResult.Success(emptyList<EntrySummary>()), withTimeout(10.seconds) { received.receive() })
        job.cancel()
    }

    // --- Text encoding ---

    @Test
    fun charactersOutsideTheBmpAreStoredAndReadBackIdentical() = runBlocking {
        val emoji = "😀🧑‍💻𝕏 ñ 日本"
        val login = create(login(name = "n $emoji", username = "u $emoji", password = "p $emoji"))
        val note = create(note(title = "t $emoji", content = emoji.repeat(40)))

        val loginDetail = (repository.getDetail(login) as VaultResult.Success).value as EntryDetail.Login
        val noteDetail = (repository.getDetail(note) as VaultResult.Success).value as EntryDetail.Note
        assertEquals("n $emoji", loginDetail.name)
        assertEquals("u $emoji", loginDetail.username)
        assertEquals("t $emoji", noteDetail.name)
        assertEquals("p $emoji", decrypted(login, "login_details", "password_enc"))
        assertEquals(emoji.repeat(40), decrypted(note, "note_details", "content_enc"))
        assertEquals("n $emoji", repository.lists(EntryQuery("n 😀")).first().single().name)
    }

    private suspend fun decrypted(id: EntryId, table: String, column: String): String {
        val blob = blob(table, column, id)!!
        val plain = (fixture.fieldCipher().decrypt(id.value, column, blob) as VaultResult.Success).value
        val chars = (decodeUtf8(plain) as VaultResult.Success).value
        plain.fill(0)
        return String(chars).also { chars.fill('\u0000') }
    }

    @Test
    fun aMalformedFieldIsRejectedWithTheFieldOnlyAndNothingIsStored() = runBlocking {
        val draft = login(name = "secret-name", password = "pa\uD83Dss")

        val result = repository.create(draft)

        val error = (result as VaultResult.Failure).error as VaultError.Validation
        assertEquals(
            listOf(DraftField.PASSWORD to ValidationError.InvalidCharacters),
            error.report.errors.map { it.field to it.error },
        )
        assertFalse("pa" in result.toString() || "secret-name" in result.toString())
        assertEquals(listOf(0L, 0L), listOf("entries", "login_details").map { fixture.count(it) })
        draft.close()
    }

    @Test
    fun aMalformedSecretThatSkippedValidationWritesNothingAndNamesOnlyTheField() = runBlocking {
        val draft = login(password = "pa\uD83Dss")

        val failure = repository.withStorage { storage ->
            val thrown = assertThrows(InvalidTextException::class.java) {
                runBlocking { storage.entries.insertDraft(draft, "id-1", 1L, storage.fields, cpu) }
            }
            assertEquals(DraftField.PASSWORD, thrown.field)
            assertEquals(null, thrown.message)
            assertFalse("pa" in thrown.toString())
            VaultResult.Success(Unit)
        }

        assertEquals(VaultResult.Success(Unit), failure)
        assertEquals(listOf(0L, 0L), listOf("entries", "login_details").map { fixture.count(it) })
        draft.close()
    }
}
