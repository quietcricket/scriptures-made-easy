package com.fojing.reader.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sutra")
data class SutraEntity(
    @PrimaryKey val slug: String,
    val title: String,
    val order: Int,
    val chunkCount: Int,
    val contentVersion: Int,
    val shortTitle: String = title,
    val description: String = "",
    val lengthNote: String = "",
)

@Entity(tableName = "chunk")
data class ChunkEntity(
    @PrimaryKey val id: String,
    val sutraSlug: String,
    val seq: Int,
    val original: String,
    val section: String? = null,
)

@Entity(tableName = "translation", primaryKeys = ["chunkId", "style"])
data class TranslationEntity(
    val chunkId: String,
    val style: String,
    val text: String,
)

@Entity(tableName = "variant_choice")
data class VariantChoiceEntity(
    @PrimaryKey val chunkId: String,
    val style: String,
)
