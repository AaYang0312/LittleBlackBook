package com.xbs.app.ui.following

import com.xbs.app.MainDispatcherRule
import com.xbs.app.awaitUntil
import com.xbs.app.data.api.ErrorEnvelopeInterceptor
import com.xbs.app.data.api.FeedApi
import com.xbs.app.data.api.InteractionApi
import com.xbs.app.data.repository.FeedRepository
import com.xbs.app.data.repository.InteractionRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class FollowingViewModelTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    private val server = MockWebServer()
    private lateinit var retrofit: Retrofit

    @Before
    fun setUp() {
        server.start()
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
        retrofit = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .client(OkHttpClient.Builder().addInterceptor(ErrorEnvelopeInterceptor()).build())
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
    }

    @After fun tearDown() = server.shutdown()

    @Test
    fun `cursor pagination loads next page and stops when nextCursor empty`() = runTest {
        server.enqueue(MockResponse().setBody("""
            {"code":0,"message":"success","data":{
              "list":[{"id":10,"user_id":2,"title":"a"}],
              "next_cursor":"1700000000000:10",
              "has_more":true
            }}
        """.trimIndent()))
        server.enqueue(MockResponse().setBody("""
            {"code":0,"message":"success","data":{
              "list":[{"id":9,"user_id":3,"title":"b"}],
              "next_cursor":"",
              "has_more":false
            }}
        """.trimIndent()))

        val vm = FollowingViewModel(
            repo = FeedRepository(retrofit.create(FeedApi::class.java)),
            interactionRepo = InteractionRepository(retrofit.create(InteractionApi::class.java)),
        )
        awaitUntil { vm.uiState.value.items.size == 1 }
        assertEquals("1700000000000:10", vm.uiState.value.nextCursor)

        vm.loadMore()
        awaitUntil { vm.uiState.value.items.size == 2 }
        assertFalse(vm.uiState.value.hasMore)
        assertNull(vm.uiState.value.nextCursor)

        // 空游标或 hasMore=false 时不应再发请求
        vm.loadMore()
        assertEquals(2, server.requestCount)
    }
}
