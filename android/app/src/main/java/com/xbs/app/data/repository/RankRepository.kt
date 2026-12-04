package com.xbs.app.data.repository

import com.xbs.app.data.api.RankApi
import com.xbs.app.data.api.dataOrThrow
import com.xbs.app.data.api.dto.NoteDto
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RankRepository @Inject constructor(
    private val api: RankApi,
) {
    suspend fun hot(size: Int = 20): Result<List<NoteDto>> = runCatching {
        api.hot(size).dataOrThrow()
    }
}
