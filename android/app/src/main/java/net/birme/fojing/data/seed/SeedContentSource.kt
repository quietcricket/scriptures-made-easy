package net.birme.fojing.data.seed

import android.content.Context
import net.birme.fojing.data.ContentSource
import net.birme.fojing.data.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SeedContentSource(private val context: Context) : ContentSource {
    private suspend fun read(path: String) = withContext(Dispatchers.IO) { context.assets.open(path).bufferedReader().use { it.readText() } }
    suspend fun terms(): List<Term> = WireFormat.parseTerms(read("seed/terms.json"))
    override suspend fun manifest(): Manifest = WireFormat.parseManifest(read("seed/manifest.json"))
    override suspend fun sutra(slug: String): SutraDoc = WireFormat.parseSutra(read("seed/sutras/$slug.json"))
}
