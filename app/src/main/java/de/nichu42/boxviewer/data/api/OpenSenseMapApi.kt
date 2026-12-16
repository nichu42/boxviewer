package de.nichu42.boxviewer.data.api

import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

interface OpenSenseMapApi {
    @GET("boxes/{boxId}")
    suspend fun getBox(
        @Path("boxId") boxId: String
    ): SenseBox

    @GET("boxes")
    suspend fun getBoxesNear(
        @Query("near") near: String, // "latitude,longitude" — API expects lat,lon (verified live 2026-12-09)
        @Query("maxDistance") maxDistance: Int, // in meters
        // New API defaults to only 5 results (max 20); request the max so nearby boxes are not cut off.
        @Query("limit") limit: Int = 20
    ): List<SenseBox>

    @GET("boxes")
    suspend fun searchBoxes(
        @Query("name") name: String,
        @Query("limit") limit: Int = 20
    ): List<SenseBox>

    @GET("boxes/{boxId}/data/{sensorId}")
    suspend fun getSensorData(
        @Path("boxId") boxId: String,
        @Path("sensorId") sensorId: String,
        @Query("limit") limit: Int = 20,
        @Query("format") format: String = "json"
    ): List<Measurement>

    /**
     * Bulk phenomenon download honoring fromDate/toDate windows (verified live
     * 2026-12-16; no 10k cap unlike the single-sensor endpoint). Streamed as
     * CSV (`sensorId,createdAt,value,lat,lon`) and aggregated on-device.
     */
    @Streaming
    @GET("boxes/data")
    suspend fun getBoxData(
        @Query("boxid") boxId: String,
        @Query("phenomenon") phenomenon: String,
        @Query("fromDate") fromDate: String,
        @Query("toDate") toDate: String,
        @Query("format") format: String = "csv"
    ): Response<ResponseBody>

    @GET("stats")
    suspend fun getStats(
        @Query("human") human: Boolean = true
    ): List<String>
}
