package com.xbs.app.data.api

import com.xbs.app.data.repository.FakeTokenStore
import com.xbs.app.di.NetworkModule
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NetworkInterceptorsTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `401 with saved token clears token, emits unauthorized, and throws ApiException`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"code":2001,"message":"未登录或登录已过期"}"""),
        )
        val tokenStore = FakeTokenStore().apply { save("expired-jwt") }
        val authEventBus = AuthEventBus()
        val client = NetworkModule.provideOkHttp(
            authInterceptor = AuthInterceptor(tokenStore),
            unauthorizedInterceptor = UnauthorizedInterceptor(tokenStore, authEventBus),
        )

        val unauthorizedDeferred = async(start = CoroutineStart.UNDISPATCHED) { authEventBus.events.first() }
        val error = runCatching {
            client.newCall(Request.Builder().url(server.url("/api/v1/feed/following")).build()).execute()
        }.exceptionOrNull()

        assertTrue(error is ApiException)
        assertEquals(2001, (error as ApiException).code)
        assertEquals("未登录或登录已过期", error.message)
        assertNull(tokenStore.token())
        unauthorizedDeferred.await()
    }
}
