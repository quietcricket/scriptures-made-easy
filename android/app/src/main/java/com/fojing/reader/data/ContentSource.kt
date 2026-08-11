package com.fojing.reader.data

import com.fojing.reader.data.model.Manifest
import com.fojing.reader.data.model.SutraDoc

interface ContentSource {
    suspend fun manifest(): Manifest
    suspend fun sutra(slug: String): SutraDoc
}
