package com.xbs.app.data.repository

import com.xbs.app.data.api.FeedApi
import com.xbs.app.data.api.dataOrThrow
import com.xbs.app.data.api.dto.FeedPage
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FeedRepository @Inject constructor(
    private val api: FeedApi,
) {
    suspend fun following(cursor: String?, size: Int = 20): Result<FeedPage> = runCatching {
        api.following(cursor, size).dataOrThrow()
    }
}
