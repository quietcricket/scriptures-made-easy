package net.birme.fojing.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        SutraEntity::class,
        ChunkEntity::class,
        TranslationEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class FojingDatabase : RoomDatabase() {

    abstract fun contentDao(): ContentDao

    companion object {
        @Volatile private var instance: FojingDatabase? = null

        fun get(context: Context): FojingDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                FojingDatabase::class.java,
                "fojing.db",
            )
                // Everything here is reloaded from the seed; reading progress lives in
                // preferences. Use real migrations once it holds anything of the reader's.
                .fallbackToDestructiveMigration()
                .build().also { instance = it }
        }
    }
}
