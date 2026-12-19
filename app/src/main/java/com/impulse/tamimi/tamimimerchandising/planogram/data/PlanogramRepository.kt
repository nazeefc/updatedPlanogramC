package com.impulse.tamimi.tamimimerchandising.planogram.data

import android.content.Context
import kotlinx.coroutines.flow.Flow

class PlanogramRepository(private val context: Context) {

    private val db = PlanogramDatabase.get(context)

    suspend fun ensureSeeded() = SeedImporter.seedIfEmpty(context, db)

    fun displays(query: String): Flow<List<DisplayEntity>> =
        db.displayDao().search(query.trim())

    fun display(displayId: String): Flow<DisplayEntity?> =
        db.displayDao().byId(displayId)

    fun skus(displayId: String): Flow<List<DisplaySkuEntity>> =
        db.displaySkuDao().forDisplay(displayId)

    companion object {
        @Volatile
        private var instance: PlanogramRepository? = null

        fun get(context: Context): PlanogramRepository =
            instance ?: synchronized(this) {
                instance ?: PlanogramRepository(context.applicationContext).also { instance = it }
            }
    }
}
