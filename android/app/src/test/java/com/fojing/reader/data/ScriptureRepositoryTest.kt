package com.fojing.reader.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.fojing.reader.data.local.FojingDatabase
import com.fojing.reader.data.model.*
import kotlinx.coroutines.test.runTest
import org.junit.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private class FakeSource(var manifestDoc: Manifest, var docs: Map<String, SutraDoc>, var failing: Boolean = false) : ContentSource {
    var manifestCalls = 0
    val sutraCalls = mutableListOf<String>()
    override suspend fun manifest(): Manifest { manifestCalls++; if (failing) error("network down"); return manifestDoc }
    override suspend fun sutra(slug: String): SutraDoc { sutraCalls += slug; if (failing) error("network down"); return docs.getValue(slug) }
}

private fun manifestOf(vararg entries: Pair<String, Int>) = Manifest(1, entries.mapIndexed { i, (slug, version) ->
    ManifestEntry(slug, "T-$slug", i + 1, 1, version)
})
private fun docOf(slug: String, version: Int, text: String) = SutraDoc(slug, version, listOf(WireChunk("$slug-0000", 0, "原文", mapOf("plain" to text))))

@RunWith(RobolectricTestRunner::class)
class ScriptureRepositoryTest {
    private lateinit var db: FojingDatabase
    @Before fun setUp() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), FojingDatabase::class.java).allowMainThreadQueries().build() }
    @After fun tearDown() = db.close()
    private fun repo(seed: FakeSource, remote: FakeSource) = ScriptureRepository(db.contentDao(), seed, remote)

    @Test fun seedIfEmptyLoadsBundledContentOnFirstRun() = runTest {
        val repository = repo(FakeSource(manifestOf("x" to 1), mapOf("x" to docOf("x", 1, "seeded"))), FakeSource(manifestOf(), emptyMap()))
        repository.seedIfEmpty()
        assertEquals(1, db.contentDao().getContentVersion("x"))
        assertEquals("seeded", repository.loadSutra("x").translations.getValue("x-0000").getValue("plain"))
    }
    @Test fun seedIfEmptyIsANoOpWhenContentAlreadyExists() = runTest {
        val seed = FakeSource(manifestOf("x" to 1), mapOf("x" to docOf("x", 1, "seeded"))); val repository = repo(seed, FakeSource(manifestOf(), emptyMap()))
        repository.seedIfEmpty(); val calls = seed.manifestCalls; repository.seedIfEmpty(); assertEquals(calls, seed.manifestCalls)
    }
    @Test fun syncDownloadsOnlySutrasWhoseVersionAdvanced() = runTest {
        val seed = FakeSource(manifestOf("x" to 1, "y" to 1), mapOf("x" to docOf("x",1,"old-x"), "y" to docOf("y",1,"old-y")))
        val remote = FakeSource(manifestOf("x" to 2, "y" to 1), mapOf("x" to docOf("x",2,"new-x"), "y" to docOf("y",1,"old-y")))
        val repository = repo(seed, remote); repository.seedIfEmpty(); val result = repository.sync()
        assertEquals(listOf("x"), result.updated); assertEquals(listOf("x"), remote.sutraCalls); assertEquals(2, db.contentDao().getContentVersion("x"))
    }
    @Test fun syncAddsSutrasThatAreNewOnTheServer() = runTest {
        val repository = repo(FakeSource(manifestOf("x" to 1), mapOf("x" to docOf("x",1,"old"))), FakeSource(manifestOf("x" to 1,"z" to 1), mapOf("x" to docOf("x",1,"old"),"z" to docOf("z",1,"new"))))
        repository.seedIfEmpty(); assertEquals(listOf("z"), repository.sync().updated); assertEquals(1, db.contentDao().getContentVersion("z"))
    }
    @Test fun aFailedSyncLeavesExistingContentIntact() = runTest {
        val repository = repo(FakeSource(manifestOf("x" to 1), mapOf("x" to docOf("x",1,"seeded"))), FakeSource(manifestOf("x" to 5), emptyMap(), true))
        repository.seedIfEmpty(); val result = repository.sync(); assertTrue(result.failed); assertEquals(1, db.contentDao().getContentVersion("x"))
    }
    @Test fun loadSutraReturnsChunksInSeqOrderWithTranslationsKeyedByChunkThenStyle() = runTest {
        val doc = SutraDoc("x", 1, listOf(WireChunk("x-0001",1,"乙。",mapOf("plain" to "B")), WireChunk("x-0000",0,"甲。",mapOf("literal" to "A","plain" to "A2"))))
        val repository = repo(FakeSource(manifestOf("x" to 1), mapOf("x" to doc)), FakeSource(manifestOf(), emptyMap())); repository.seedIfEmpty(); val loaded = repository.loadSutra("x")
        assertEquals(listOf(0,1), loaded.chunks.map { it.seq }); assertEquals(mapOf("literal" to "A","plain" to "A2"), loaded.translations.getValue("x-0000"))
    }
}
