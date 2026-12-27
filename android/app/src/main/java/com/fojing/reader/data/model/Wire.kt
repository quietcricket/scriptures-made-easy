package com.fojing.reader.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Manifest(
    val schema: Int,
    val sutras: List<ManifestEntry>,
)

@Serializable
data class ManifestEntry(
    val slug: String,
    val title: String,
    val order: Int,
    @SerialName("chunk_count") val chunkCount: Int,
    @SerialName("content_version") val contentVersion: Int,
    @SerialName("short_title") val shortTitle: String = title,
    val description: String = "",
    @SerialName("length_note") val lengthNote: String = "",
)

@Serializable
data class SutraDoc(
    val slug: String,
    @SerialName("content_version") val contentVersion: Int,
    val chunks: List<WireChunk>,
)

@Serializable
data class WireChunk(
    val id: String,
    val seq: Int,
    val original: String,
    val translations: Map<String, String> = emptyMap(),
    val section: String? = null,
)

/** A hard word: how it is read, what it means, and a short note. */
@Serializable
data class Term(val term: String, val reading: String, val meaning: String, val note: String)

object WireFormat {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseManifest(text: String): Manifest = json.decodeFromString(text)

    fun parseTerms(text: String): List<Term> = json.decodeFromString(text)

    fun parseSutra(text: String): SutraDoc = json.decodeFromString(text)
}
