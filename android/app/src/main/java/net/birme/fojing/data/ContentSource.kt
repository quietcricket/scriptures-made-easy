package net.birme.fojing.data

import net.birme.fojing.data.model.Manifest
import net.birme.fojing.data.model.SutraDoc

interface ContentSource {
    suspend fun manifest(): Manifest
    suspend fun sutra(slug: String): SutraDoc
}
