package com.xbs.app.ui.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xbs.app.data.api.dto.CommentDto
import com.xbs.app.data.api.dto.NoteDto
import com.xbs.app.data.api.dto.authorDisplayName
import com.xbs.app.data.repository.InteractionRepository
import com.xbs.app.data.repository.NoteRepository
import com.xbs.app.data.repository.UserRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ReplyTarget(
    val parentId: Long,
    val replyToUserId: Long,
    val replyToName: String,
)

data class DetailUiState(
    val note: NoteDto? = null,
    val currentUserId: Long? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val liked: Boolean = false,
    val likeCount: Long = 0,
    val collected: Boolean = false,
    val collectCount: Long = 0,
    val followed: Boolean = false,
    val comments: List<CommentDto> = emptyList(),
    val commentsHasMore: Boolean = true,
    val isLoadingComments: Boolean = false,
    val commentCount: Long = 0,
    val repliesByParent: Map<Long, List<CommentDto>> = emptyMap(),
    val repliesHasMore: Map<Long, Boolean> = emptyMap(),
    val loadingRepliesFor: Set<Long> = emptySet(),
    val replyTarget: ReplyTarget? = null,
    val isDeleting: Boolean = false,
)

private const val COMMENT_PAGE_SIZE = 20

@HiltViewModel
class DetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val noteRepo: NoteRepository,
    private val interactionRepo: InteractionRepository,
    private val userRepo: UserRepository? = null,
) : ViewModel() {

    constructor(
        noteId: Long,
        noteRepo: NoteRepository,
        interactionRepo: InteractionRepository,
        userRepo: UserRepository? = null,
    ) : this(
        SavedStateHandle(mapOf("noteId" to noteId)),
        noteRepo,
        interactionRepo,
        userRepo,
    )

    private val noteId: Long = checkNotNull(savedStateHandle["noteId"])

    private val _uiState = MutableStateFlow(DetailUiState())
    val uiState: StateFlow<DetailUiState> = _uiState.asStateFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 2)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    private val _deleted = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val deleted: SharedFlow<Unit> = _deleted.asSharedFlow()

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            userRepo?.me()?.onSuccess { me ->
                _uiState.update { it.copy(currentUserId = me.id) }
            }
            noteRepo.detail(noteId)
                .onSuccess { n ->
                    _uiState.update {
                        it.copy(
                            note = n,
                            liked = n.liked,
                            collected = n.collected,
                            likeCount = n.likeCount,
                            collectCount = n.collectCount,
                            commentCount = n.commentCount,
                        )
                    }
                }
                .onFailure { e -> _uiState.update { it.copy(error = e.message ?: "加载失败") } }
            _uiState.update { it.copy(isLoading = false) }
            refreshComments()
        }
    }

    fun toggleLike() {
        val target = !_uiState.value.liked
        val delta = if (target) 1L else -1L
        _uiState.update { it.copy(liked = target, likeCount = (it.likeCount + delta).coerceAtLeast(0L)) }
        viewModelScope.launch {
            interactionRepo.setLiked(noteId, target).onFailure {
                _uiState.update { it.copy(liked = !target, likeCount = (it.likeCount - delta).coerceAtLeast(0L)) }
                _toasts.emit("操作失败，请重试")
            }
        }
    }

    fun toggleCollect() {
        val target = !_uiState.value.collected
        val delta = if (target) 1L else -1L
        _uiState.update { it.copy(collected = target, collectCount = (it.collectCount + delta).coerceAtLeast(0L)) }
        viewModelScope.launch {
            interactionRepo.setCollected(noteId, target).onFailure {
                _uiState.update { it.copy(collected = !target, collectCount = (it.collectCount - delta).coerceAtLeast(0L)) }
                _toasts.emit("操作失败，请重试")
            }
        }
    }

    fun toggleFollow() {
        val authorId = _uiState.value.note?.userId ?: return
        val target = !_uiState.value.followed
        _uiState.update { it.copy(followed = target) }
        viewModelScope.launch {
            interactionRepo.setFollowed(authorId, target).onFailure {
                _uiState.update { it.copy(followed = !target) }
                _toasts.emit("操作失败，请重试")
            }
        }
    }

    private fun refreshComments() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingComments = true) }
            interactionRepo.listComments(noteId, cursor = null)
                .onSuccess { list ->
                    _uiState.update { it.copy(comments = list, commentsHasMore = list.size >= COMMENT_PAGE_SIZE) }
                }
            _uiState.update { it.copy(isLoadingComments = false) }
        }
    }

    fun loadMoreComments() {
        val s = _uiState.value
        if (s.isLoadingComments || !s.commentsHasMore) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingComments = true) }
            interactionRepo.listComments(noteId, cursor = s.comments.lastOrNull()?.id)
                .onSuccess { list ->
                    _uiState.update {
                        it.copy(
                            comments = (it.comments + list).distinctBy { c -> c.id },
                            commentsHasMore = list.size >= COMMENT_PAGE_SIZE,
                        )
                    }
                }
            _uiState.update { it.copy(isLoadingComments = false) }
        }
    }

    /** 选中一条评论作为回复目标；两级楼中楼规则：回复子评论仍挂在顶级 parentId 下，并记录 replyToUserId。 */
    fun startReply(comment: CommentDto) {
        val target = if (comment.parentId == 0L) {
            ReplyTarget(parentId = comment.id, replyToUserId = 0L, replyToName = comment.authorDisplayName)
        } else {
            ReplyTarget(parentId = comment.parentId, replyToUserId = comment.userId, replyToName = comment.authorDisplayName)
        }
        _uiState.update { it.copy(replyTarget = target) }
    }

    fun cancelReply() {
        _uiState.update { it.copy(replyTarget = null) }
    }

    fun loadReplies(parentId: Long) {
        val s = _uiState.value
        if (parentId in s.loadingRepliesFor) return
        val existing = s.repliesByParent[parentId].orEmpty()
        viewModelScope.launch {
            _uiState.update { it.copy(loadingRepliesFor = it.loadingRepliesFor + parentId) }
            interactionRepo.listReplies(noteId, parentId, cursor = existing.lastOrNull()?.id, size = COMMENT_PAGE_SIZE)
                .onSuccess { list ->
                    _uiState.update { cur ->
                        val merged = (cur.repliesByParent[parentId].orEmpty() + list).distinctBy { it.id }
                        cur.copy(
                            repliesByParent = cur.repliesByParent + (parentId to merged),
                            repliesHasMore = cur.repliesHasMore + (parentId to (list.size >= COMMENT_PAGE_SIZE)),
                        )
                    }
                }
                .onFailure { _toasts.emit("回复加载失败") }
            _uiState.update { it.copy(loadingRepliesFor = it.loadingRepliesFor - parentId) }
        }
    }

    fun sendComment(content: String) {
        val trimmed = content.trim()
        if (trimmed.isBlank()) return
        val target = _uiState.value.replyTarget
        viewModelScope.launch {
            interactionRepo.createComment(
                noteId = noteId,
                content = trimmed,
                parentId = target?.parentId ?: 0L,
                replyTo = target?.replyToUserId ?: 0L,
            )
                .onSuccess { c ->
                    if (c.parentId == 0L) {
                        _uiState.update {
                            it.copy(
                                comments = listOf(c) + it.comments,
                                commentCount = it.commentCount + 1,
                                replyTarget = null,
                            )
                        }
                    } else {
                        _uiState.update { cur ->
                            val existing = cur.repliesByParent[c.parentId].orEmpty()
                            val updatedReplies = (existing + c).distinctBy { it.id }
                            val updatedComments = cur.comments.map { parent ->
                                if (parent.id == c.parentId) parent.copy(replyCount = parent.replyCount + 1)
                                else parent
                            }
                            cur.copy(
                                comments = updatedComments,
                                repliesByParent = cur.repliesByParent + (c.parentId to updatedReplies),
                                commentCount = cur.commentCount + 1,
                                replyTarget = null,
                            )
                        }
                    }
                }
                .onFailure { _toasts.emit("评论失败，请重试") }
        }
    }

    fun deleteNote() {
        if (_uiState.value.isDeleting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isDeleting = true) }
            noteRepo.delete(noteId)
                .onSuccess { _deleted.emit(Unit) }
                .onFailure { _toasts.emit("删除失败，请重试") }
            _uiState.update { it.copy(isDeleting = false) }
        }
    }
}
