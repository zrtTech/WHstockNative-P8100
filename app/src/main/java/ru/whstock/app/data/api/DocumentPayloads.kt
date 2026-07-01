package ru.whstock.app.data.api

import com.google.gson.annotations.SerializedName

/**
 * Типизированный payload документа, отправляемый в middleware → 1С УНФ через
 * `POST /post-document`. Все поля, специфичные для отдельных типов документов
 * (например, `writeoffReason` только для WRITEOFF, `priceType` только для PRICE),
 * объявлены `nullable` и опускаются Gson-ом из тела запроса при `null`.
 *
 * Замена прежнего `Map<String, Any?>`: структура контракта теперь видна на уровне
 * типов, а изменение имени поля автоматически обновится во всех местах кода.
 *
 * Имена полей в JSON совпадают с теми, что были у Map-версии (см. SyncRepository.toPayload):
 * - `id`, `name`, `status`, `createdAt`, `syncStatus`, `items` — общие;
 * - `organization`, `writeoffReason`, `priceType`, `currency`, `docWarehouse` — справочники 1С;
 * - `priceBatchKey`, `upsertDailyPriceDocument` — дневной upsert-контракт для PRICE;
 * - `closedAt`, `sentAt`, `notes`, `responsible` — метаданные документа.
 */
data class DocumentPayload(
    val id: String,
    val name: String,
    val status: String,
    val createdAt: String,
    val syncStatus: String,
    val items: List<DocumentItemPayload>,
    val organization: String? = null,
    val writeoffReason: String? = null,
    val priceType: String? = null,
    val currency: String? = null,
    val priceBatchKey: String? = null,
    val upsertDailyPriceDocument: Boolean? = null,
    val closedAt: String? = null,
    val docWarehouse: String? = null,
    val sentAt: String? = null,
    val notes: String? = null,
    val responsible: String? = null
)

/**
 * Строка документа.
 *
 * Имена полей сжаты (`w`, `m`, `p`, `wh`, `dens`, `comp`, `oldP`, `rate`) ради
 * пропускной способности — на тысячах строк за смену экономия ощутимая.
 * Маппинг в человекочитаемые объекты 1С УНФ выполняется на стороне middleware.
 */
data class DocumentItemPayload(
    val id: String,
    val art: String,
    val ts: String,
    val uid: String? = null,
    val charUid: String? = null,
    val charName: String? = null,
    val namePrint: String? = null,
    val fullName: String? = null,
    @SerializedName("w") val width: String? = null,
    @SerializedName("dens") val density: String? = null,
    val brand: String? = null,
    @SerializedName("comp") val composition: String? = null,
    val images: List<String>? = null,
    val cuts: List<ReceiveCutPayload>? = null,
    @SerializedName("fromWh") val fromWarehouse: String? = null,
    val fromCell: String? = null,
    @SerializedName("toWh") val toWarehouse: String? = null,
    val toCell: String? = null,
    @SerializedName("wh") val warehouse: String? = null,
    val cell: String? = null,
    /** Метраж, форматированный как `"%.2f"`. Заполняется только если > 0. */
    @SerializedName("m") val meters: String? = null,
    /** Единица измерения 1С (например, "м"). Передаётся только вместе с meters. */
    val uom: String? = null,
    /** Цена документа (для PRICE). В валюте `currency`. */
    @SerializedName("p") val price: String? = null,
    @SerializedName("oldP") val oldPrice: String? = null,
    /** Снимок цены в рублях (для PRICE — снимок на момент сохранения строки). */
    val priceRub: String? = null,
    val priceRubOld: String? = null,
    /** Курс валюты документа к рублю — снимок (для PRICE). */
    @SerializedName("rate") val fxRate: String? = null,
    /** Валюта строки PRICE — снимок. Иначе `null`. */
    val currency: String? = null
)

/**
 * Отрез ткани (для документа RECEIVE — приёмка с указанием склада, ячейки и метража).
 */
data class ReceiveCutPayload(
    @SerializedName("wh") val warehouse: String,
    @SerializedName("m") val meters: Double,
    @SerializedName("c") val cell: String
)
