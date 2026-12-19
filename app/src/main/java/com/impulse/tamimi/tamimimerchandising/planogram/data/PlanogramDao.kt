package com.impulse.tamimi.tamimimerchandising.planogram.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DisplayDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(displays: List<DisplayEntity>)

    @Query("SELECT COUNT(*) FROM displays")
    suspend fun count(): Int

    /**
     * Displays for the list screen. [query] is matched against the display ID and
     * the category; pass an empty string for "everything".
     */
    @Query(
        """
        SELECT * FROM displays
        WHERE (:query = ''
               OR display_id LIKE '%' || :query || '%'
               OR category LIKE '%' || :query || '%')
        ORDER BY display_id ASC
        """
    )
    fun search(query: String): Flow<List<DisplayEntity>>

    @Query("SELECT * FROM displays WHERE display_id = :displayId")
    fun byId(displayId: String): Flow<DisplayEntity?>
}

@Dao
interface DisplaySkuDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(skus: List<DisplaySkuEntity>)

    @Query("SELECT COUNT(*) FROM display_skus")
    suspend fun count(): Int

    @Query("SELECT * FROM display_skus WHERE display_id = :displayId ORDER BY id ASC")
    fun forDisplay(displayId: String): Flow<List<DisplaySkuEntity>>
}
