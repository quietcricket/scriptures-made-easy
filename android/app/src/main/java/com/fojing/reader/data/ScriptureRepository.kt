package com.fojing.reader.data

import com.fojing.reader.data.local.*
import com.fojing.reader.data.model.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

data class SyncResult(val updated: List<String>, val failed: Boolean)
data class LoadedSutra(val chunks: List<ChunkEntity>, val translations: Map<String, Map<String, String>>)

class ScriptureRepository(private val dao: ContentDao, private val seed: ContentSource, private val remote: ContentSource) {
    fun observeSutras(): Flow<List<SutraEntity>> = dao.observeSutras()
    suspend fun seedIfEmpty() {
        if (dao.observeSutras().first().isNotEmpty()) return
        seed.manifest().sutras.forEach { store(it, seed.sutra(it.slug)) }
    }
    suspend fun sync(): SyncResult {
        val updated = mutableListOf<String>()
        return try {
            remote.manifest().sutras.forEach { entry ->
                if (dao.getContentVersion(entry.slug)?.let { it >= entry.contentVersion } != true) { store(entry, remote.sutra(entry.slug)); updated += entry.slug }
            }; SyncResult(updated, false)
        } catch (_: Exception) { SyncResult(updated, true) }
    }
    suspend fun loadSutra(slug: String): LoadedSutra = LoadedSutra(dao.getChunks(slug), dao.getTranslations(slug).groupBy { it.chunkId }.mapValues { (_, rows) -> rows.associate { it.style to it.text } })
    private suspend fun store(entry: ManifestEntry, doc: SutraDoc) {
        dao.replaceSutra(SutraEntity(doc.slug, entry.title, entry.order, doc.chunks.size, doc.contentVersion), doc.chunks.map { ChunkEntity(it.id, doc.slug, it.seq, it.original) }, doc.chunks.flatMap { c -> c.translations.map { (style, text) -> TranslationEntity(c.id, style, text) } })
    }
}
