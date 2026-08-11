package com.fojing.reader.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DaoTest {

    private lateinit var db: FojingDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            FojingDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun sutra(version: Int) =
        SutraEntity(slug = "x", title = "测试经", order = 1, chunkCount = 2, contentVersion = version)

    private val chunks = listOf(
        ChunkEntity(id = "x-0000", sutraSlug = "x", seq = 0, original = "甲。"),
        ChunkEntity(id = "x-0001", sutraSlug = "x", seq = 1, original = "乙。"),
    )

    private val translations = listOf(
        TranslationEntity(chunkId = "x-0000", style = "literal", text = "A"),
        TranslationEntity(chunkId = "x-0000", style = "plain", text = "B"),
        TranslationEntity(chunkId = "x-0001", style = "plain", text = "D"),
    )

    @Test
    fun replaceSutraStoresContentAndItIsReadBack() = runTest {
        db.contentDao().replaceSutra(sutra(1), chunks, translations)

        assertEquals(1, db.contentDao().getContentVersion("x"))
        assertEquals(listOf("x-0000", "x-0001"), db.contentDao().getChunks("x").map { it.id })
        assertEquals(3, db.contentDao().getTranslations("x").size)
    }

    @Test
    fun getContentVersionIsNullForAnUnknownSutra() = runTest {
        assertNull(db.contentDao().getContentVersion("nope"))
    }

    @Test
    fun getChunksComeBackOrderedBySeq() = runTest {
        db.contentDao().replaceSutra(sutra(1), chunks.reversed(), translations)
        assertEquals(listOf(0, 1), db.contentDao().getChunks("x").map { it.seq })
    }

    @Test
    fun replaceSutraRemovesChunksThatNoLongerExist() = runTest {
        db.contentDao().replaceSutra(sutra(1), chunks, translations)
        db.contentDao().replaceSutra(sutra(2), listOf(chunks[0]), listOf(translations[0]))

        assertEquals(2, db.contentDao().getContentVersion("x"))
        assertEquals(listOf("x-0000"), db.contentDao().getChunks("x").map { it.id })
        assertEquals(1, db.contentDao().getTranslations("x").size)
    }

    @Test
    fun observeSutrasEmitsInOrderColumnOrder() = runTest {
        db.contentDao().replaceSutra(
            SutraEntity("b", "乙经", order = 2, chunkCount = 0, contentVersion = 1),
            emptyList(), emptyList(),
        )
        db.contentDao().replaceSutra(
            SutraEntity("a", "甲经", order = 1, chunkCount = 0, contentVersion = 1),
            emptyList(), emptyList(),
        )
        assertEquals(listOf("a", "b"), db.contentDao().observeSutras().first().map { it.slug })
    }

    @Test
    fun choicesRoundTripAndClear() = runTest {
        db.choiceDao().setChoice("x-0000", "gloss")
        assertEquals(mapOf("x-0000" to "gloss"), db.choiceDao().observeChoices().first().associate { it.chunkId to it.style })

        db.choiceDao().setChoice("x-0000", "plain")
        assertEquals(mapOf("x-0000" to "plain"), db.choiceDao().observeChoices().first().associate { it.chunkId to it.style })

        db.choiceDao().clearChoices()
        assertEquals(emptyList<VariantChoiceEntity>(), db.choiceDao().observeChoices().first())
    }
}
