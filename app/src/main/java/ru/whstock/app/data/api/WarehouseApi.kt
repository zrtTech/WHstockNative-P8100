package ru.whstock.app.data.api

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query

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

    @POST("post-document")
    suspend fun postDocument(@Body body: PostDocumentRequest): Response<SimpleResult>

    @POST("trigger-sync")
    suspend fun triggerSync(): Response<TriggerSyncResponse>

    @GET("stats")
    suspend fun stats(): Response<StatsResponse>

    @GET("warehouses")
    suspend fun warehouses(): Response<List<String>>

    @GET("cells")
    suspend fun cells(): Response<List<String>>

    @GET("printers")
    suspend fun printers(): Response<PrintersResponse>

    @POST("print-label")
    suspend fun printLabel(@Body body: PrintLabelRequest): Response<SimpleResult>

    @POST("print-hanger")
    suspend fun printHanger(@Body body: PrintHangerRequest): Response<SimpleResult>

    @POST("print-a4")
    suspend fun printA4(@Body body: PrintA4Request): Response<SimpleResult>
}
