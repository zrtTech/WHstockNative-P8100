package ru.whstock.app.data.model

import ru.whstock.app.core.common.JsonCodec
import ru.whstock.app.core.common.TextNormalizers
import ru.whstock.app.data.api.CharacteristicDto
import ru.whstock.app.data.api.ProductDto
import ru.whstock.app.data.api.StockRowDto
import ru.whstock.app.data.db.DocumentAuditEntity
import ru.whstock.app.data.db.DocumentEntity
import ru.whstock.app.data.db.DocumentItemEntity
import ru.whstock.app.data.db.DocumentWithItems
import ru.whstock.app.data.db.ProductCacheEntity
import ru.whstock.app.domain.model.DocumentAuditRecord
import ru.whstock.app.domain.model.DocumentItem
import ru.whstock.app.domain.model.DocumentStatus
import ru.whstock.app.domain.model.DocumentType
import ru.whstock.app.domain.model.Product
import ru.whstock.app.domain.model.ProductCharacteristic
import ru.whstock.app.domain.model.ReceiveCut
import ru.whstock.app.domain.model.StockRow
import ru.whstock.app.domain.model.SyncState
import ru.whstock.app.domain.model.WarehouseDocument

fun StockRowDto.toDomain(): StockRow = StockRow(
    warehouse = TextNormalizers.normalizeWarehouse(warehouse ?: wh.orEmpty()),
    cell = TextNormalizers.normalizeCell(cell ?: shelf.orEmpty()),
    meters = TextNormalizers.normalizeMeters(meters ?: m ?: qty ?: 0.0)
)

fun CharacteristicDto.toDomain(): ProductCharacteristic = ProductCharacteristic(
    uid = TextNormalizers.normalizeUid(uid).orEmpty(),
    name = name.orEmpty(),
    priceRub = priceRub ?: 0.0,
    stockRows = stockRows.orEmpty().map { it.toDomain() }
)

fun ProductDto.toDomain(): Product {
    val resolvedRows = when {
        !stockRows.isNullOrEmpty() -> stockRows
        !stocks.isNullOrEmpty() -> stocks
        else -> emptyList()
    }
    val resolvedImages = images ?: photos ?: gallery ?: emptyList()
    return Product(
    uid = TextNormalizers.normalizeUid(uid ?: id).orEmpty(),
    articul = TextNormalizers.normalizeArticle(articul ?: article.orEmpty()),
        name = name.orEmpty(),
        namePrint = namePrint ?: printName.orEmpty(),
        fullName = fullName ?: fullname.orEmpty(),
        priceRub = priceRub ?: price ?: 0.0,
        priceUe = priceUe ?: 0.0,
        width = width.orEmpty(),
        composition = composition.orEmpty(),
        brand = brand.orEmpty(),
        density = density ?: dens.orEmpty(),
        qty = qty ?: 0.0,
        ean13 = ean13.orEmpty(),
        images = resolvedImages,
        stockRows = resolvedRows.map { it.toDomain() },
        characteristics = characteristics.orEmpty().map { it.toDomain() }
    )
}

fun Product.toCacheEntity(cacheKey: String): ProductCacheEntity = ProductCacheEntity(
    cacheKey = cacheKey,
    uid = uid,
    articul = articul,
    name = name,
    namePrint = namePrint,
    fullName = fullName,
    priceRub = priceRub,
    priceUe = priceUe,
    width = width,
    composition = composition,
    brand = brand,
    density = density,
    qty = qty,
    ean13 = ean13,
    imagesJson = JsonCodec.toJson(images),
    stockRowsJson = JsonCodec.toJson(stockRows),
    characteristicsJson = JsonCodec.toJson(characteristics),
    cachedAt = System.currentTimeMillis()
)

fun ProductCacheEntity.toDomain(): Product = Product(
    uid = uid,
    articul = articul,
    name = name,
    namePrint = namePrint,
    fullName = fullName,
    priceRub = priceRub,
    priceUe = priceUe,
    width = width,
    composition = composition,
    brand = brand,
    density = density,
    qty = qty,
    ean13 = ean13,
    images = JsonCodec.fromJson<List<String>>(imagesJson).orEmpty(),
    stockRows = JsonCodec.fromJson<List<StockRow>>(stockRowsJson).orEmpty().map {
        it.copy(
            warehouse = TextNormalizers.normalizeWarehouse(it.warehouse),
            cell = TextNormalizers.normalizeCell(it.cell),
            meters = TextNormalizers.normalizeMeters(it.meters)
        )
    },
    characteristics = JsonCodec.fromJson<List<ProductCharacteristic>>(characteristicsJson).orEmpty().map { characteristic ->
        characteristic.copy(
            stockRows = characteristic.stockRows.map { row ->
                row.copy(
                    warehouse = TextNormalizers.normalizeWarehouse(row.warehouse),
                    cell = TextNormalizers.normalizeCell(row.cell),
                    meters = TextNormalizers.normalizeMeters(row.meters)
                )
            }
        )
    }
)

fun DocumentWithItems.toDomain(): WarehouseDocument = WarehouseDocument(
    id = document.id,
    type = DocumentType.fromName(document.type),
    name = document.name,
    status = DocumentStatus.valueOf(document.status),
    createdAt = document.createdAt,
    closedAt = document.closedAt,
    docWarehouse = document.docWarehouse,
    syncState = SyncState.valueOf(document.syncStatus),
    sentAt = document.sentAt,
    notes = document.notes,
    responsible = document.responsible,
    oneCRef = document.oneCRef,
    items = items.sortedByDescending { it.ts }.map { it.toDomain() }
)

fun DocumentItemEntity.toDomain(): DocumentItem = DocumentItem(
    id = id,
    art = art,
    uid = uid,
    charUid = charUid,
    charName = charName,
    timestamp = ts,
    namePrint = namePrint,
    fullName = fullName,
    width = width,
    density = density,
    brand = brand,
    composition = composition,
    images = JsonCodec.fromJson<List<String>>(imagesJson).orEmpty(),
    cuts = JsonCodec.fromJson<List<ReceiveCut>>(cutsJson).orEmpty(),
    fromWarehouse = fromWarehouse,
    fromCell = fromCell,
    toWarehouse = toWarehouse,
    toCell = toCell,
    warehouse = warehouse,
    cell = cell,
    meters = meters,
    newPrice = newPrice,
    oldPrice = oldPrice,
    priceDocCurrency = priceDocCurrency,
    priceFxRate = priceFxRate,
    priceRubSnapshot = priceRubSnapshot,
    priceUeSnapshot = priceUeSnapshot,
    priceOldRubSnapshot = priceOldRubSnapshot,
    priceOldUeSnapshot = priceOldUeSnapshot
)

fun WarehouseDocument.toEntity(): DocumentEntity = DocumentEntity(
    id = id,
    type = type.name,
    name = name,
    status = status.name,
    createdAt = createdAt,
    closedAt = closedAt,
    docWarehouse = docWarehouse,
    syncStatus = syncState.name,
    sentAt = sentAt,
    notes = notes,
    responsible = responsible,
    oneCRef = oneCRef
)

fun DocumentItem.toEntity(documentId: String): DocumentItemEntity = DocumentItemEntity(
    id = id,
    documentId = documentId,
    art = art,
    uid = uid,
    charUid = charUid,
    charName = charName,
    ts = timestamp,
    namePrint = namePrint,
    fullName = fullName,
    width = width,
    density = density,
    brand = brand,
    composition = composition,
    imagesJson = JsonCodec.toJson(images),
    cutsJson = JsonCodec.toJson(cuts),
    fromWarehouse = fromWarehouse,
    fromCell = fromCell,
    toWarehouse = toWarehouse,
    toCell = toCell,
    warehouse = warehouse,
    cell = cell,
    meters = meters,
    newPrice = newPrice,
    oldPrice = oldPrice,
    priceDocCurrency = priceDocCurrency,
    priceFxRate = priceFxRate,
    priceRubSnapshot = priceRubSnapshot,
    priceUeSnapshot = priceUeSnapshot,
    priceOldRubSnapshot = priceOldRubSnapshot,
    priceOldUeSnapshot = priceOldUeSnapshot
)

fun DocumentAuditEntity.toDomain(): DocumentAuditRecord = DocumentAuditRecord(
    id = id,
    docId = docId,
    action = action,
    employeeId = employeeId,
    employeeName = employeeName,
    createdAt = createdAt,
    payloadJson = payloadJson
)
