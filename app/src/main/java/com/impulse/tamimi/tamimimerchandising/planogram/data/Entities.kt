package com.impulse.tamimi.tamimimerchandising.planogram.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Table 1 - one row per display, taken from the "Display Level" sheet of
 * `S507 Display and SKU List.xlsx` (Team 4 only).
 *
 * [category] and [skuCount] are not in that sheet; they are rolled up from the
 * "SKU Level" sheet while seeding, because the display list screen shows them.
 */
@Entity(
    tableName = "displays",
    indices = [Index("store"), Index("merchandiser")]
)
data class DisplayEntity(
    @PrimaryKey
    @ColumnInfo(name = "display_id") val displayId: String,
    @ColumnInfo(name = "store") val store: String,
    @ColumnInfo(name = "team") val team: Int,
    @ColumnInfo(name = "merchandiser") val merchandiser: String,
    /** 1 = the merchandiser finished this display, 0 = not done yet. */
    @ColumnInfo(name = "completion") val completion: Int,
    /** Row order inside the sheet, kept so the list can show the original order. */
    @ColumnInfo(name = "sheet_index") val sheetIndex: Int,
    /** URL of the approved planogram image. */
    @ColumnInfo(name = "planogram_url") val planogramUrl: String?,
    /** URL of the photo the employee took after merchandising. */
    @ColumnInfo(name = "after_image_url") val afterImageUrl: String?,
    /** When the after-image was taken, epoch millis. Null when there is no photo. */
    @ColumnInfo(name = "after_image_time") val afterImageTime: Long?,
    /** Rolled up from the SKU table, e.g. "Cereal". */
    @ColumnInfo(name = "category") val category: String?,
    /** How many SKUs this display is planned to carry. */
    @ColumnInfo(name = "sku_count") val skuCount: Int
)

/**
 * Table 2 - one row per SKU planned on a display, taken from the "SKU Level"
 * sheet for the Team 4 displays stored in [DisplayEntity].
 */
@Entity(
    tableName = "display_skus",
    foreignKeys = [
        ForeignKey(
            entity = DisplayEntity::class,
            parentColumns = ["display_id"],
            childColumns = ["display_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("display_id"), Index("article_no")]
)
data class DisplaySkuEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "display_id") val displayId: String,
    @ColumnInfo(name = "store") val store: String,
    @ColumnInfo(name = "merchandiser") val merchandiser: String,
    @ColumnInfo(name = "completion") val completion: Int,
    /** Raw category from the sheet, e.g. "4011 CEREAL". */
    @ColumnInfo(name = "category3") val category3: String?,
    @ColumnInfo(name = "article_no") val articleNo: String,
    @ColumnInfo(name = "sku_name") val skuName: String,
    @ColumnInfo(name = "sku_image_url") val skuImageUrl: String?
)
