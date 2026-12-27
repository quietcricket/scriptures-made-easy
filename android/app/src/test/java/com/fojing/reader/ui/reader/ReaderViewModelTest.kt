package com.fojing.reader.ui.reader

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.fojing.reader.data.ContentSource
import com.fojing.reader.data.ScriptureRepository
import com.fojing.reader.data.local.ChunkEntity
import com.fojing.reader.data.local.FojingDatabase
import com.fojing.reader.data.local.ReaderPreferences
import com.fojing.reader.data.local.Styles
import com.fojing.reader.data.local.ViewMode
import com.fojing.reader.data.model.Manifest
import com.fojing.reader.data.model.ManifestEntry
import com.fojing.reader.data.model.SutraDoc
import com.fojing.reader.data.model.Term
import com.fojing.reader.data.model.WireChunk
import com.fojing.reader.ui.home.HomeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

private object ThreeChunks : ContentSource {
    override suspend fun manifest() = Manifest(1, listOf(ManifestEntry("x", "经", 1, 3, 1)))
    override suspend fun sutra(slug: String) = SutraDoc(
        "x", 1,
        List(3) { WireChunk("x-$it", it, "原$it", mapOf("plain" to "白$it", "literal" to "直$it")) },
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ReaderViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: FojingDatabase
    private lateinit var repository: ScriptureRepository
    private lateinit var preferences: ReaderPreferences

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), FojingDatabase::class.java)
            .allowMainThreadQueries().build()
        repository = ScriptureRepository(db.contentDao(), ThreeChunks, ThreeChunks)
        preferences = ReaderPreferences(
            PreferenceDataStoreFactory.create { File(tmp.root, "test.preferences_pb") },
        )
        runBlocking { repository.applySeed() }
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
        db.close()
    }

    private fun reader(startSeq: Int = 0) =
        ReaderViewModel("x", startSeq, repository, db.choiceDao(), preferences)

    private fun ReaderViewModel.await(condition: (ReaderUiState) -> Boolean) =
        runBlocking { withTimeout(5_000) { uiState.first(condition) } }

    @Test fun switchingAVariantKeepsTheReadingPosition() {
        val vm = reader()
        vm.await { !it.loading }
        vm.onVisibleChunkChanged(2)
        vm.chooseVariant("x-2", Styles.LITERAL)

        val state = vm.await { it.rows[2].style == Styles.LITERAL }
        assertEquals("直2", state.rows[2].text)
        assertEquals(Styles.PLAIN, state.rows[0].style)
        assertEquals(2, state.currentSeq)
    }

    @Test fun changingTheDefaultStyleLeavesExplicitChoicesAlone() {
        val vm = reader()
        vm.await { !it.loading }
        vm.chooseVariant("x-0", Styles.PLAIN)
        runBlocking { preferences.setDefaultStyle(Styles.LITERAL) }

        val state = vm.await { it.rows[1].style == Styles.LITERAL && it.rows[0].style == Styles.PLAIN }
        assertEquals("白0", state.rows[0].text)
        assertEquals("直1", state.rows[1].text)
    }

    @Test fun homeOffersTheLineReachedWhileItIsAlive() = runBlocking {
        val home = HomeViewModel(repository, preferences)
        val fresh = withTimeout(5_000) { home.uiState.first { it.rows.isNotEmpty() } }
        assertEquals("未读", fresh.rows.single().status)
        assertNull(fresh.resume)

        reader().onVisibleChunkChanged(1)
        val resumed = withTimeout(5_000) { home.uiState.first { it.resume != null } }
        assertEquals("原1", resumed.resume?.line)
        assertEquals("读到第 2 句", resumed.rows.single().status)

        preferences.clearProgress()
        withTimeout(5_000) { home.uiState.first { it.resume == null && !it.rows.single().started } }
        Unit
    }

    @Test fun viewModeIsRemembered() = runBlocking {
        reader().setViewMode(ViewMode.ORIGINAL)
        withTimeout(5_000) { preferences.observeSettings().first { it.viewMode == ViewMode.ORIGINAL } }
        Unit
    }

    @Test fun theLongestTermWinsAndSpansNeverOverlap() {
        val terms = listOf("菩提", "菩提萨埵", "般若").map { Term(it, "", "", "") }
        val text = "菩提萨埵依般若得菩提"
        assertEquals(listOf("菩提萨埵", "般若", "菩提"), findTerms(text, terms).map { text.substring(it.start, it.end) })
    }

    @Test fun aRepeatedWordIsDottedOncePerSection() {
        val terms = listOf("须菩提", "菩提").map { Term(it, "", "", "") }
        val chunks = listOf("甲" to "须菩提！菩提", null to "须菩提！", "乙" to "须菩提！")
            .mapIndexed { i, (section, text) -> ChunkEntity("c$i", "x", i, text, section) }
        val marked = markTerms(chunks, terms).mapValues { (_, line) -> line.marked.map { it.term.term } }
        assertEquals(mapOf("c0" to listOf("须菩提", "菩提"), "c1" to emptyList(), "c2" to listOf("须菩提")), marked)
    }
}
