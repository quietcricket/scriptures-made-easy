package com.fojing.reader.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        SutraEntity::class,
        ChunkEntity::class,
        TranslationEntity::class,
        VariantChoiceEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class FojingDatabase : RoomDatabase() {

    abstract fun contentDao(): ContentDao
    abstract fun choiceDao(): ChoiceDao

    companion object {
        @Volatile private var instance: FojingDatabase? = null

        fun get(context: Context): FojingDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                FojingDatabase::class.java,
                "fojing.db",
            )
                // v2 split passages into lines, so v1 choices no longer point at the same
                // text. Content is reloaded from the seed. Use real migrations after release.
                .fallbackToDestructiveMigration()
                .build().also { instance = it }
        }
    }
}
