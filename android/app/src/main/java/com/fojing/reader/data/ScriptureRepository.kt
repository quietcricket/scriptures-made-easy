package com.fojing.reader.data

import com.fojing.reader.data.local.*
import com.fojing.reader.data.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

data class SyncResult(val updated: List<String>, val failed: Boolean)
data class LoadedSutra(val chunks: List<ChunkEntity>, val translations: Map<String, Map<String, String>>)

class ScriptureRepository(private val dao: ContentDao, private val seed: ContentSource, private val remote: ContentSource) {
    fun observeSutras(): Flow<List<SutraEntity>> = dao.observeSutras()
    /** Loads bundled content that is missing or newer than what is stored, so app updates reach old installs. */
    suspend fun applySeed() {
        pull(seed)
    }

    suspend fun sync(): SyncResult {
        val updated = mutableListOf<String>()
        return try {
            pull(remote, updated)
            SyncResult(updated, false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            SyncResult(updated, true)
        }
    }

    private suspend fun pull(source: ContentSource, updated: MutableList<String> = mutableListOf()) {
        source.manifest().sutras.forEach { entry ->
            val stored = dao.getContentVersion(entry.slug)
            if (stored == null || stored < entry.contentVersion) {
                store(entry, source.sutra(entry.slug))
                updated += entry.slug
            }
        }
    }

    suspend fun loadSutra(slug: String): LoadedSutra = LoadedSutra(dao.getChunks(slug), dao.getTranslations(slug).groupBy { it.chunkId }.mapValues { (_, rows) -> rows.associate { it.style to it.text } })
    private suspend fun store(entry: ManifestEntry, doc: SutraDoc) {
        dao.replaceSutra(SutraEntity(doc.slug, entry.title, entry.order, doc.chunks.size, doc.contentVersion, entry.shortTitle, entry.description, entry.lengthNote), doc.chunks.map { ChunkEntity(it.id, doc.slug, it.seq, it.original, it.section) }, doc.chunks.flatMap { c -> c.translations.map { (style, text) -> TranslationEntity(c.id, style, text) } })
    }
}
