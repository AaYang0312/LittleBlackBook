package com.xbs.app.data.repository

import com.xbs.app.data.api.ErrorEnvelopeInterceptor
import com.xbs.app.data.api.FeedApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class FeedRepositoryTest {
    private val server = MockWebServer()
    private lateinit var repo: FeedRepository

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
            .create(FeedApi::class.java)
        repo = FeedRepository(api)
    }

    @After fun tearDown() = server.shutdown()

    @Test
    fun `following parses FeedPage with string cursor and passes cursor query`() = runTest {
        server.enqueue(MockResponse().setBody("""
            {"code":0,"message":"success","data":{
              "list":[{"id":201,"user_id":9,"title":"bigv","liked":true,"author":{"id":9,"nickname":"BigV"}}],
              "next_cursor":"1700000000000:201",
              "has_more":true
            }}
        """.trimIndent()))
        val p1 = repo.following(cursor = null).getOrThrow()
        assertEquals(1, p1.list.size)
        assertTrue(p1.list[0].liked)
        assertEquals("BigV", p1.list[0].author?.nickname)
        assertEquals("1700000000000:201", p1.nextCursor)
        assertTrue(p1.hasMore)
        assertEquals("/feed/following?size=20", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"code":0,"message":"success","data":{"list":[],"next_cursor":"","has_more":false}}"""))
        repo.following(cursor = p1.nextCursor).getOrThrow()
        assertEquals("/feed/following?cursor=1700000000000%3A201&size=20", server.takeRequest().path)
    }
}
