package com.xbs.app.ui.profile

import com.xbs.app.MainDispatcherRule
import com.xbs.app.awaitUntil
import com.xbs.app.data.api.ErrorEnvelopeInterceptor
import com.xbs.app.data.api.InteractionApi
import com.xbs.app.data.api.NoteApi
import com.xbs.app.data.api.UserApi
import com.xbs.app.data.repository.FakeTokenStore
import com.xbs.app.data.repository.InteractionRepository
import com.xbs.app.data.repository.NoteRepository
import com.xbs.app.data.repository.UserRepository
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

class ProfileViewModelTest {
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
    fun `loads user and notes including null list then updates profile`() = runTest {
        server.enqueue(MockResponse().setBody("""{"code":0,"message":"success","data":{"id":7,"username":"alice","nickname":"Alice"}}"""))
        server.enqueue(MockResponse().setBody("""{"code":0,"message":"success","data":{"list":null,"next_cursor":0,"has_more":false}}"""))
        server.enqueue(MockResponse().setBody("""{"code":0,"message":"success","data":{"id":7,"username":"alice","nickname":"新名字","bio":"你好"}}"""))

        val vm = ProfileViewModel(
            userRepo = UserRepository(retrofit.create(UserApi::class.java), FakeTokenStore()),
            noteRepo = NoteRepository(retrofit.create(NoteApi::class.java)),
            interactionRepo = InteractionRepository(retrofit.create(InteractionApi::class.java)),
        )
        awaitUntil { vm.uiState.value.user?.id == 7L && !vm.uiState.value.isRefreshing }
        assertTrue(vm.uiState.value.notes.isEmpty())

        vm.updateProfile("新名字", "你好")
        awaitUntil { vm.uiState.value.user?.nickname == "新名字" }
        assertEquals("你好", vm.uiState.value.user?.bio)
    }
}
