package com.fojing.reader.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WireTest {

    private val manifestJson = """
        {"schema":1,"sutras":[
          {"slug":"xinjing","title":"般若波罗蜜多心经","order":1,
           "chunk_count":12,"content_version":3}
        ]}
    """.trimIndent()

    private val sutraJson = """
        {"slug":"xinjing","content_version":3,"chunks":[
          {"id":"xinjing-0000","seq":0,"original":"甲。",
           "translations":{"literal":"A","plain":"B","gloss":"C"}},
          {"id":"xinjing-0001","seq":1,"original":"乙。",
           "translations":{"plain":"D"}}
        ]}
    """.trimIndent()

    @Test
    fun parsesManifestWithSnakeCaseFields() {
        val manifest = WireFormat.parseManifest(manifestJson)
        assertEquals(1, manifest.schema)
        assertEquals(1, manifest.sutras.size)
        val entry = manifest.sutras.first()
        assertEquals("xinjing", entry.slug)
        assertEquals("般若波罗蜜多心经", entry.title)
        assertEquals(12, entry.chunkCount)
        assertEquals(3, entry.contentVersion)
    }

    @Test
    fun parsesSutraDocumentAndItsChunks() {
        val doc = WireFormat.parseSutra(sutraJson)
        assertEquals("xinjing", doc.slug)
        assertEquals(3, doc.contentVersion)
        assertEquals(2, doc.chunks.size)
        assertEquals("xinjing-0000", doc.chunks[0].id)
        assertEquals("甲。", doc.chunks[0].original)
    }

    @Test
    fun keepsAllThreeStyleKeys() {
        val doc = WireFormat.parseSutra(sutraJson)
        assertEquals(mapOf("literal" to "A", "plain" to "B", "gloss" to "C"), doc.chunks[0].translations)
    }

    @Test
    fun toleratesAChunkMissingSomeStyles() {
        val doc = WireFormat.parseSutra(sutraJson)
        assertEquals(mapOf("plain" to "D"), doc.chunks[1].translations)
    }

    @Test
    fun ignoresUnknownFieldsSoTheServerCanAddThemLater() {
        val forwardCompatible = """
            {"schema":1,"generated_at":"2026-08-07T00:00:00Z","sutras":[
              {"slug":"x","title":"T","order":1,"chunk_count":0,
               "content_version":1,"future_field":42}
            ]}
        """.trimIndent()
        val manifest = WireFormat.parseManifest(forwardCompatible)
        assertEquals("x", manifest.sutras.first().slug)
    }

    @Test
    fun rejectsMalformedJson() {
        var threw = false
        try {
            WireFormat.parseManifest("{not json")
        } catch (e: Exception) {
            threw = true
        }
        assertTrue(threw)
    }
}
