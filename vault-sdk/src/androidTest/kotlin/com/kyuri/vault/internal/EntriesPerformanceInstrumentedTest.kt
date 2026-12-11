package com.kyuri.vault.internal

import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.entries.EntryQuery
import com.kyuri.vault.entries.EntryType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * RNF-19: 1,000 entries are listed and filtered in under 100 ms.
 *
 * Method: a real vault (Room over `sqlcipher-android`, on this device) with 1,000 entries of the four types, names with
 * and without accents and 250 Logins with a username. One timed run is the first emission of
 * `observeSummaries(query)` collected on a fresh subscription: lease, the Room list query with its joins, the
 * normalization of the query and of every name and username, the type filter, the subtitle mapping and the delivery
 * of the list. The database is already open and the JIT is warm: [WARM_UP] runs of each query come first, then
 * [RUNS] timed runs; the assertion is on the median of the timed runs of each query, because a single run on a shared
 * emulator can be hit by a garbage collection or a scheduler pause. Every run is logged under the tag `Rnf19`.
 */
@RunWith(AndroidJUnit4::class)
class EntriesPerformanceInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var fixture: EntriesFixture

    @Before
    fun setUp() = runBlocking {
        fixture = EntriesFixture(context, "entries-performance")
        fixture.unlock()
        seed()
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    private suspend fun seed() {
        fixture.sql { db ->
            for (i in 0 until ENTRIES) {
                val id = arrayOf<Any?>("id-$i")
                val name = listOf("Café $i", "Ñandú $i", "Item $i")[i % 3]
                val entry = arrayOf<Any?>("id-$i", TYPES[i % 4], name, i.toLong(), i.toLong())
                db.execSQL("INSERT INTO entries VALUES(?,?,?,?,?)", entry)
                when (i % 4) {
                    0 -> {
                        val login = arrayOf<Any?>("id-$i", if (i % 8 == 0) "user$i" else null)
                        db.execSQL("INSERT INTO login_details VALUES(?,?,x'01')", login)
                    }
                    1 -> db.execSQL(CARD_INSERT, id)
                    2 -> db.execSQL("INSERT INTO wifi_details VALUES(?,'WPA2',x'01')", id)
                    else -> db.execSQL("INSERT INTO note_details VALUES(?,x'01')", id)
                }
            }
        }
    }

    private suspend fun timeMs(query: EntryQuery): Pair<Double, Int> {
        val start = System.nanoTime()
        val list = fixture.repository.lists(query).first()
        return (System.nanoTime() - start) / NANOS_PER_MS to list.size
    }

    private suspend fun median(label: String, query: EntryQuery, expectedSize: Int) {
        repeat(WARM_UP) { assertEquals(expectedSize, timeMs(query).second) }
        val times = List(RUNS) { timeMs(query).first }
        val median = times.sorted()[RUNS / 2]
        val runs = times.joinToString { "%.1f".format(Locale.ROOT, it) }
        Log.i(TAG, "api=${Build.VERSION.SDK_INT} $label: median=${"%.1f".format(Locale.ROOT, median)} ms runs=[$runs]")
        assertTrue("$label: median $median ms is not under $LIMIT_MS ms", median < LIMIT_MS)
    }

    @Test
    fun listingAThousandEntriesTakesUnder100Ms() = runBlocking {
        median("list all", EntryQuery(), ENTRIES)
    }

    @Test
    fun searchingAndFilteringAThousandEntriesTakesUnder100Ms() = runBlocking {
        // "cafe" matches the 334 names "Café n", found without the accent and in another case.
        median("search cafe", EntryQuery("CAFE"), ENTRIES / 3 + 1)
        // Type and text together: Logins whose name or username contains "nandu".
        val logins = (0 until ENTRIES).count { it % 4 == 0 && it % 3 == 1 }
        median("search nandu + LOGIN", EntryQuery("ñandu", EntryType.LOGIN), logins)
        median("filter CARD", EntryQuery(type = EntryType.CARD), ENTRIES / 4)
        // A query that matches nothing still normalizes every name.
        median("search no match", EntryQuery("zzzz"), 0)
    }

    private companion object {
        const val TAG = "Rnf19"
        const val CARD_INSERT = "INSERT INTO card_details VALUES(?,'Ana',x'01','1234',12,2030,x'01')"
        const val ENTRIES = 1000
        const val WARM_UP = 5
        const val RUNS = 9
        const val LIMIT_MS = 100.0
        const val NANOS_PER_MS = 1_000_000.0
        val TYPES = listOf("LOGIN", "CARD", "WIFI", "NOTE")
    }
}
