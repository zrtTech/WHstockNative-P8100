package ru.whstock.app.data.repo

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import ru.whstock.app.core.common.TextNormalizers
import ru.whstock.app.data.api.PrintStockRowPayload
import ru.whstock.app.data.api.UpdateProductRequest
import ru.whstock.app.data.db.ProductDao
import ru.whstock.app.data.model.toCacheEntity
import ru.whstock.app.data.model.toDomain
import ru.whstock.app.domain.model.Product
import ru.whstock.app.domain.model.ProductCharacteristic
import ru.whstock.app.domain.model.StockRow

/** Products older than this are evicted from cache on startup. */
private const val CACHE_TTL_MS = 7L * 24 * 3600_000L

class ProductRepository(
    private val apiFactory: ApiFactory,
    private val productDao: ProductDao,
    private val settingsRepository: SettingsRepository,
    private val logRepository: LogRepository
) {
    /** Evict stale cache entries. Call once at startup from AppContainer. */
    suspend fun evictStaleCache() {
        runCatching { productDao.evictOlderThan(System.currentTimeMillis() - CACHE_TTL_MS) }
    }

    suspend fun searchProductByCode(code: String, explicitType: String? = null): Result<Product> = runCatching {
        val rawCode = code.trim()
        val settings = settingsRepository.getSettings()
        if (settings.developerOfflineMode || settings.kioskDemoMode || settings.serverUrl.isBlank()) {
            return@runCatching demoProduct(rawCode)
        }
        val api = apiFactory.create(settings) ?: error("URL сервера не настроен")
        val types = when {
            explicitType == "articul" -> listOf("articul")
            explicitType == "char_articul" -> listOf("char_articul", "articul")
            TextNormalizers.isUid(rawCode) -> listOf("uid")
            else -> listOf("barcode", "char_articul", "articul")
        }

        // Fire all type requests in parallel — first successful response wins.
        // For a barcode miss across 3 types, reduces latency from 3× sequential to 1× parallel.
        val product: Product = if (types.size == 1) {
            val response = api.product(rawCode, types[0])
            if (response.isSuccessful && response.body() != null) response.body()!!.toDomain()
            else error("HTTP ${response.code()}")
        } else {
            coroutineScope {
                val deferred = types.map { type ->
                    async { runCatching { api.product(rawCode, type) }.getOrNull() }
                }
                deferred.awaitAll()
                    .firstOrNull { it?.isSuccessful == true && it.body() != null }
                    ?.body()?.toDomain()
                    ?: error("Товар не найден")
            }
        }

        // Cache by both articul and raw code so future barcode lookups hit cache
        productDao.upsert(product.toCacheEntity(product.articul.ifBlank { rawCode }))
        if (rawCode != product.articul) {
            productDao.upsert(product.toCacheEntity(rawCode))
        }
        product
    }.recoverCatching {
        productDao.getByKey(code.trim())?.toDomain() ?: throw it
    }.onFailure {
        logRepository.log("product search: ${it.message}")
    }

    suspend fun resolveCodeToArt(code: String): String = searchProductByCode(code).getOrNull()?.articul ?: code

    suspend fun pushProductChanges(product: Product): Result<Unit> = runCatching {
        val api = apiFactory.apiOrNull() ?: error("URL сервера не настроен")
        val photoBase64 = product.pendingPhotoBase64?.let { src ->
            ru.whstock.app.core.common.ImagePayloads.toBase64ForUpload(src)
        }
        // Только метаданные — остатки управляются через документы (AutoDocumentGenerator)
        val body = UpdateProductRequest(
            uid = product.uid,
            articul = product.articul,
            priceRub = product.priceRub,
            namePrint = product.namePrint.ifBlank { product.name },
            fullName = product.fullName,
            newPhoto = photoBase64,
            width = product.width,
            composition = product.composition,
            brand = product.brand,
            density = product.density
        )
        val response = api.updateProduct(body)
        require(response.isSuccessful) { "HTTP ${response.code()}" }
        product.pendingPhotoBase64?.let { ru.whstock.app.core.common.ImagePayloads.deleteLocalFile(it) }
        productDao.upsert(product.copy(pendingPhotoBase64 = null).toCacheEntity(product.articul))
    }.onFailure { logRepository.log("update product: ${it.message}") }

    private fun demoProduct(code: String): Product {
        val articul = code.trim().ifBlank { "DEMO-001" }.uppercase()
        val isPremium = articul.contains("LP") || articul.contains("PIANA")
        val brand = if (isPremium) "Loro Piana" else "DemoBrand"
        val baseName = if (isPremium) "Кашемир пальтовый" else "Демо-ткань"
        val composition = if (isPremium) "90%КАШЕМИР 10%ШЕРСТЬ" else "50%CO 40%WV 10%EA"
        val width = if (isPremium) "150" else "140"
        val density = if (isPremium) "180" else "220"
        val price = if (isPremium) 4590.0 else 1290.0
        val stockRows = listOf(
            StockRow("Магазин", "A1", 2.5),
            StockRow("розница", "B-03", 1.2),
            StockRow("склад", "C-14", 7.0)
        )

        return Product(
            uid = "00000000-0000-0000-0000-000000000001",
            articul = articul,
            name = "$baseName $articul",
            namePrint = baseName,
            fullName = "$baseName для проверки поиска и печати в демо-режиме",
            priceRub = price,
            width = width,
            composition = composition,
            brand = brand,
            density = density,
            qty = stockRows.sumOf { it.meters },
            stockRows = stockRows,
            characteristics = listOf(
                ProductCharacteristic(
                    uid = "char-${articul.lowercase()}-01",
                    name = "Натуральный / ${width}см",
                    priceRub = price,
                    stockRows = stockRows
                ),
                ProductCharacteristic(
                    uid = "char-${articul.lowercase()}-02",
                    name = "Тёмный / ${width}см",
                    priceRub = price + 150.0,
                    stockRows = listOf(
                        StockRow("Магазин", "A2", 1.0),
                        StockRow("склад", "C-18", 4.5)
                    )
                )
            )
        )
    }
}
