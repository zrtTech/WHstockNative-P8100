package ru.whstock.app.data.api

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query
import retrofit2.http.POST
import okhttp3.ResponseBody

interface WarehouseApi {
    @GET("health")
    suspend fun health(): Response<HealthResponse>

    @GET("product")
    suspend fun product(
        @Query("id") id: String,
        @Query("type") type: String
    ): Response<ProductDto>

    @POST("update-product")
    suspend fun updateProduct(@Body body: UpdateProductRequest): Response<SimpleResult>

    /**
     * Проводка документа в 1С УНФ через middleware.
     *
     * Заголовок `Idempotency-Key` — обязателен. Middleware ДОЛЖЕН:
     *   1. При первом POST с новым ключом — провести документ, сохранить
     *      `Idempotency-Key → oneCRef` (на 30 дней минимум), вернуть oneCRef.
     *   2. При повторном POST с тем же ключом — НЕ проводить заново, а вернуть
     *      200 OK + сохранённый oneCRef. Это защищает от дублей, когда клиент
     *      не получил ответ из-за обрыва связи.
     *   3. Если ключ отсутствует (legacy-клиент) — по умолчанию дедуплицировать
     *      по `data.id` (UUID документа), чтобы не сломать старые установки.
     */
    @POST("post-document")
    suspend fun postDocument(
        @Header("Idempotency-Key") idempotencyKey: String,
        @Header("X-Correlation-Id") correlationId: String,
        @Body body: PostDocumentRequest
    ): Response<SimpleResult>

    /**
     * Отмена проведения документа в 1С УНФ.
     * Middleware вызывает Документ.ОтменитьПроведение() по переданному Ref.
     * Если эндпоинт не реализован — возвращает 404, игнорируется на клиенте.
     *
     * Заголовок `Idempotency-Key` — обязателен. Повторный запрос с тем же ключом
     * на уже отменённом документе ДОЛЖЕН вернуть 200 OK.
     */
    @POST("cancel-document")
    suspend fun cancelDocument(
        @Header("Idempotency-Key") idempotencyKey: String,
        @Header("X-Correlation-Id") correlationId: String,
        @Body body: CancelDocumentRequest
    ): Response<SimpleResult>

    @POST("trigger-sync")
    suspend fun triggerSync(): Response<TriggerSyncResponse>

    @GET("stats")
    suspend fun stats(): Response<StatsResponse>

    @GET("warehouses")
    suspend fun warehouses(): Response<List<String>>

    @GET("cells")
    suspend fun cells(
        @Query("warehouse") warehouse: String? = null
    ): Response<ResponseBody>

    /**
     * Справочники 1С УНФ: организации, единицы измерения, виды цен, статьи списания.
     * Middleware получает их напрямую из 1С и возвращает одним запросом.
     * Если эндпоинт не реализован на сервере — возвращает 404, игнорируется.
     */
    @GET("references")
    suspend fun references(): Response<OneCReferencesResponse>

    @GET("printers")
    suspend fun printers(): Response<PrintersResponse>

    @POST("print-label")
    suspend fun printLabel(@Body body: PrintLabelRequest): Response<SimpleResult>

    @POST("print-hanger")
    suspend fun printHanger(@Body body: PrintHangerRequest): Response<SimpleResult>

    @POST("print-a4")
    suspend fun printA4(@Body body: PrintA4Request): Response<SimpleResult>
}
