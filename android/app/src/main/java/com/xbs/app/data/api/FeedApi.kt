package com.xbs.app.data.api

import com.xbs.app.data.api.dto.FeedPage
import retrofit2.http.GET
import retrofit2.http.Query

interface FeedApi {
    /** cursor 为上一页返回的 next_cursor；首页传 null（不带参数）。 */
    @GET("feed/following")
    suspend fun following(@Query("cursor") cursor: String? = null, @Query("size") size: Int = 20): ApiResponse<FeedPage>
}
