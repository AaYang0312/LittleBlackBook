package com.xbs.app.ui.rank

import com.xbs.app.MainDispatcherRule
import com.xbs.app.awaitUntil
import com.xbs.app.data.api.ErrorEnvelopeInterceptor
import com.xbs.app.data.api.InteractionApi
import com.xbs.app.data.api.RankApi
import com.xbs.app.data.repository.InteractionRepository
import com.xbs.app.data.repository.RankRepository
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
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class HotRankViewModelTest {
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
    fun `loads hot rank and toggles like optimistically`() = runTest {
        server.enqueue(MockResponse().setBody("""
            {"code":0,"message":"success","data":[
              {"id":88,"user_id":1,"title":"热帖1","like_count":100,"liked":false}
            ]}
        """.trimIndent()))
        server.enqueue(MockResponse().setBody("""{"code":0,"message":"success"}"""))

        val vm = HotRankViewModel(
            rankRepo = RankRepository(retrofit.create(RankApi::class.java)),
            interactionRepo = InteractionRepository(retrofit.create(InteractionApi::class.java)),
        )
        awaitUntil { vm.uiState.value.items.size == 1 }
        assertEquals("热帖1", vm.uiState.value.items[0].title)

        vm.toggleLike(88L)
        assertTrue(vm.uiState.value.items[0].liked)
        assertEquals(101L, vm.uiState.value.items[0].likeCount)
    }
}
