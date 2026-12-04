package com.xbs.app.data.repository

import com.xbs.app.data.api.ErrorEnvelopeInterceptor
import com.xbs.app.data.api.InteractionApi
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

class InteractionRepositoryTest {
    private val server = MockWebServer()
    private lateinit var repo: InteractionRepository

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
            .create(InteractionApi::class.java)
        repo = InteractionRepository(api)
    }

    @After fun tearDown() = server.shutdown()

    @Test
    fun `createComment sends parent_id and reply_to and parses authors`() = runTest {
        server.enqueue(MockResponse().setBody("""
            {"code":0,"message":"success","data":{
              "id":301,"note_id":10,"user_id":2,"content":"回复你","parent_id":100,"reply_to":3,
              "reply_count":0,
              "author":{"id":2,"nickname":"Bob"},
              "reply_to_author":{"id":3,"nickname":"Carol"}
            }}
        """.trimIndent()))

        val c = repo.createComment(noteId = 10, content = "回复你", parentId = 100, replyTo = 3).getOrThrow()
        assertEquals(100L, c.parentId)
        assertEquals(3L, c.replyTo)
        assertEquals("Bob", c.author?.nickname)
        assertEquals("Carol", c.replyToAuthor?.nickname)

        val req = server.takeRequest()
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"parent_id\":100"))
        assertTrue(body.contains("\"reply_to\":3"))
    }

    @Test
    fun `listReplies queries replies endpoint with cursor`() = runTest {
        server.enqueue(MockResponse().setBody("""
            {"code":0,"message":"success","data":[
              {"id":302,"note_id":10,"user_id":4,"content":"hi","parent_id":100,"reply_to":0}
            ]}
        """.trimIndent()))
        val list = repo.listReplies(noteId = 10, commentId = 100, cursor = 301).getOrThrow()
        assertEquals(1, list.size)
        assertEquals("/notes/10/comments/100/replies?cursor=301&size=20", server.takeRequest().path)
    }
}
