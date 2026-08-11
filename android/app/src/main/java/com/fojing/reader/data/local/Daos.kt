package com.fojing.reader.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ContentDao {

    @Query("SELECT * FROM sutra ORDER BY `order` ASC")
    fun observeSutras(): Flow<List<SutraEntity>>

    @Query("SELECT contentVersion FROM sutra WHERE slug = :slug")
    suspend fun getContentVersion(slug: String): Int?

    @Query("SELECT * FROM chunk WHERE sutraSlug = :slug ORDER BY seq ASC")
    suspend fun getChunks(slug: String): List<ChunkEntity>

    @Query(
        "SELECT t.* FROM translation t " +
            "INNER JOIN chunk c ON c.id = t.chunkId WHERE c.sutraSlug = :slug",
    )
    suspend fun getTranslations(slug: String): List<TranslationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSutra(sutra: SutraEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunks(chunks: List<ChunkEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTranslations(translations: List<TranslationEntity>)

    @Query("DELETE FROM translation WHERE chunkId IN (SELECT id FROM chunk WHERE sutraSlug = :slug)")
    suspend fun deleteTranslationsFor(slug: String)

    @Query("DELETE FROM chunk WHERE sutraSlug = :slug")
    suspend fun deleteChunksFor(slug: String)

    @Transaction
    suspend fun replaceSutra(
        sutra: SutraEntity,
        chunks: List<ChunkEntity>,
        translations: List<TranslationEntity>,
    ) {
        deleteTranslationsFor(sutra.slug)
        deleteChunksFor(sutra.slug)
        upsertSutra(sutra)
        insertChunks(chunks)
        insertTranslations(translations)
    }
}

@Dao
interface ChoiceDao {

    @Query("SELECT * FROM variant_choice")
    fun observeChoices(): Flow<List<VariantChoiceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setChoice(choice: VariantChoiceEntity)

    suspend fun setChoice(chunkId: String, style: String) =
        setChoice(VariantChoiceEntity(chunkId, style))

    @Query("DELETE FROM variant_choice")
    suspend fun clearChoices()
}
