package ru.whstock.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "document_items",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("documentId"),
        Index("art")
    ]
)
data class DocumentItemEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val art: String,
    val uid: String?,
    val charUid: String?,
    val charName: String?,
    val ts: Long,
    val namePrint: String,
    val fullName: String,
    val width: String,
    val density: String,
    val brand: String,
    val composition: String,
    val imagesJson: String,
    val cutsJson: String,
    val fromWarehouse: String,
    val fromCell: String,
    val toWarehouse: String,
    val toCell: String,
    val warehouse: String,
    val cell: String,
    val meters: Double,
    val newPrice: String,
    val oldPrice: String,
    val priceDocCurrency: String = "",
    val priceFxRate: String = "",
    val priceRubSnapshot: String = "",
    val priceUeSnapshot: String = "",
    val priceOldRubSnapshot: String = "",
    val priceOldUeSnapshot: String = ""
)
