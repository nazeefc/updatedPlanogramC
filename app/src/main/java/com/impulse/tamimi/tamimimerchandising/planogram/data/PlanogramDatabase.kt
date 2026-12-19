package com.impulse.tamimi.tamimimerchandising.planogram.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [DisplayEntity::class, DisplaySkuEntity::class],
    version = 1,
    exportSchema = false
)
abstract class PlanogramDatabase : RoomDatabase() {

    abstract fun displayDao(): DisplayDao
    abstract fun displaySkuDao(): DisplaySkuDao

    companion object {
        private const val NAME = "planogram.db"

        @Volatile
        private var instance: PlanogramDatabase? = null

        fun get(context: Context): PlanogramDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PlanogramDatabase::class.java,
                    NAME
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
    }
}
