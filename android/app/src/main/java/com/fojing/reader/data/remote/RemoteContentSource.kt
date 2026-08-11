package com.fojing.reader.data.remote

import com.fojing.reader.data.ContentSource
import com.fojing.reader.data.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import java.io.IOException

class RemoteContentSource(private val baseUrl: String, private val client: OkHttpClient = OkHttpClient()) : ContentSource {
    private suspend fun get(path: String) = withContext(Dispatchers.IO) { client.newCall(Request.Builder().url("${baseUrl.trimEnd('/')}/$path").build()).execute().use { response -> if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $path"); response.body?.string() ?: throw IOException("empty body for $path") } }
    override suspend fun manifest(): Manifest = WireFormat.parseManifest(get("manifest.json"))
    override suspend fun sutra(slug: String): SutraDoc = WireFormat.parseSutra(get("sutras/$slug.json"))
}
