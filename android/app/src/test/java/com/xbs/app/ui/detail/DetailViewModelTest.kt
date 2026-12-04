package com.xbs.app.ui.detail

import app.cash.turbine.test
import com.xbs.app.MainDispatcherRule
import com.xbs.app.awaitUntil
import com.xbs.app.data.api.ErrorEnvelopeInterceptor
import com.xbs.app.data.api.InteractionApi
import com.xbs.app.data.api.NoteApi
import com.xbs.app.data.api.UserApi
import com.xbs.app.data.api.dto.AuthorDto
import com.xbs.app.data.api.dto.CommentDto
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class DetailViewModelTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    private val server = MockWebServer()
    private lateinit var retrofit: Retrofit
    private lateinit var vm: DetailViewModel

    private val noteBody = """
        {"code":0,"message":"success","data":{"id":7,"user_id":2,"title":"t","content":"c",
         "cover_url":"u","images":["u"],"like_count":10,"collect_count":5,"comment_count":1,
         "liked":false,"collected":false,"author":{"id":2,"nickname":"作者A"},
         "created_at":"2026-08-12T10:00:00Z"}}
    """.trimIndent()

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
        vm = DetailViewModel(
            noteId = 7,
            noteRepo = NoteRepository(retrofit.create(NoteApi::class.java)),
            interactionRepo = InteractionRepository(retrofit.create(InteractionApi::class.java)),
        )
    }

    @After fun tearDown() = server.shutdown()

    @Test
    fun `toggleLike optimistic increment then confirm`() = runTest {
        server.enqueue(MockResponse().setBody(noteBody))
        server.enqueue(MockResponse().setBody("""{"code":0,"message":"success","data":[]}"""))
        server.enqueue(MockResponse().setBody("""{"code":0,"message":"success"}"""))
        vm.load()
        awaitUntil { vm.uiState.value.note != null }
        assertEquals(10L, vm.uiState.value.likeCount)

        vm.toggleLike()
        assertTrue(vm.uiState.value.liked)
        awaitUntil { vm.uiState.value.likeCount == 11L }
    }

    @Test
    fun `toggleLike rolls back on failure`() = runTest {
        server.enqueue(MockResponse().setBody(noteBody))
        server.enqueue(MockResponse().setBody("""{"code":0,"message":"success","data":[]}"""))
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"code":-1,"message":"boom"}"""))
        vm.load()
        awaitUntil { vm.uiState.value.note != null }

        vm.toggleLike()
        awaitUntil { !vm.uiState.value.liked }
        assertEquals(10L, vm.uiState.value.likeCount)
        assertFalse(vm.uiState.value.liked)
    }

    @Test
    fun `load initializes liked collected and currentUserId from server`() = runTest {
        val vmWithUser = DetailViewModel(
            noteId = 7,
            noteRepo = NoteRepository(retrofit.create(NoteApi::class.java)),
            interactionRepo = InteractionRepository(retrofit.create(InteractionApi::class.java)),
            userRepo = UserRepository(retrofit.create(UserApi::class.java), FakeTokenStore()),
        )
        server.enqueue(MockResponse().setBody("""{"code":0,"message":"success","data":{"id":2,"username":"a"}}"""))
        server.enqueue(MockResponse().setBody("""
            {"code":0,"message":"success","data":{"id":7,"user_id":2,"title":"t","like_count":11,"collect_count":6,
             "comment_count":0,"liked":true,"collected":true}}
        """.trimIndent()))
        server.enqueue(MockResponse().setBody("""{"code":0,"message":"success","data":[]}"""))

        vmWithUser.load()
        awaitUntil { vmWithUser.uiState.value.note != null }
        assertTrue(vmWithUser.uiState.value.liked)
        assertTrue(vmWithUser.uiState.value.collected)
        assertEquals(2L, vmWithUser.uiState.value.currentUserId)
    }

    @Test
    fun `two-level threaded replies load and send correctly`() = runTest {
        server.enqueue(MockResponse().setBody(noteBody))
        server.enqueue(MockResponse().setBody("""
            {"code":0,"message":"success","data":[
              {"id":100,"note_id":7,"user_id":3,"content":"顶级评论","parent_id":0,"reply_to":0,"reply_count":1,
               "author":{"id":3,"nickname":"Carol"}}
            ]}
        """.trimIndent()))
        server.enqueue(MockResponse().setBody("""
            {"code":0,"message":"success","data":[
              {"id":101,"note_id":7,"user_id":4,"content":"一级回复","parent_id":100,"reply_to":0,
               "author":{"id":4,"nickname":"Dave"}}
            ]}
        """.trimIndent()))
        server.enqueue(MockResponse().setBody("""
            {"code":0,"message":"success","data":{
              "id":102,"note_id":7,"user_id":2,"content":"回复Dave","parent_id":100,"reply_to":4,
              "author":{"id":2,"nickname":"Alice"},"reply_to_author":{"id":4,"nickname":"Dave"}
            }}
        """.trimIndent()))

        vm.load()
        awaitUntil { vm.uiState.value.comments.size == 1 }

        vm.loadReplies(100)
        awaitUntil { vm.uiState.value.repliesByParent[100]?.size == 1 }

        // 点击子评论 Dave，验证锚定在顶级评论 100 且 reply_to = 4
        val child = CommentDto(
            id = 101, noteId = 7, userId = 4, content = "一级回复",
            parentId = 100, author = AuthorDto(4, "Dave"),
        )
        vm.startReply(child)
        assertEquals(100L, vm.uiState.value.replyTarget?.parentId)
        assertEquals(4L, vm.uiState.value.replyTarget?.replyToUserId)

        vm.sendComment("回复Dave")
        awaitUntil { vm.uiState.value.repliesByParent[100]?.size == 2 }
        assertNull(vm.uiState.value.replyTarget)
        assertEquals(2L, vm.uiState.value.comments[0].replyCount)
        assertEquals(2L, vm.uiState.value.commentCount)
    }

    @Test
    fun `deleteNote emits deleted event`() = runTest {
        server.enqueue(MockResponse().setBody("""{"code":0,"message":"success"}"""))
        vm.deleted.test {
            vm.deleteNote()
            awaitItem()
        }
    }
}
