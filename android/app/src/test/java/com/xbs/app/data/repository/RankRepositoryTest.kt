package com.xbs.app.data.repository

import com.xbs.app.data.api.ErrorEnvelopeInterceptor
import com.xbs.app.data.api.RankApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class RankRepositoryTest {
    private val server = MockWebServer()
    private lateinit var repo: RankRepository

    @Before
    fun setUp() {
        server.start()
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .client(OkHttpClient.Builder().addInterceptor(ErrorEnvelopeInterceptor()).build())
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(RankApi::class.java)
        repo = RankRepository(api)
    }

    @After fun tearDown() = server.shutdown()

    @Test
    fun `hot parses ranked notes list`() = runTest {
        server.enqueue(MockResponse().setBody("""
            {"code":0,"message":"success","data":[
              {"id":501,"user_id":1,"title":"top1","like_count":999,"liked":true},
              {"id":502,"user_id":2,"title":"top2","like_count":500,"liked":false}
            ]}
        """.trimIndent()))
        val list = repo.hot(size = 20).getOrThrow()
        assertEquals(2, list.size)
        assertEquals(501L, list[0].id)
        assertEquals("/rank/hot?size=20", server.takeRequest().path)
    }
}
