package com.xbs.app.ui.profile

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xbs.app.data.api.dto.NoteDto
import com.xbs.app.data.api.dto.UserDto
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

data class ProfileUiState(
    val user: UserDto? = null,
    val notes: List<NoteDto> = emptyList(),
    val notesNextCursor: Long = 0,
    val notesHasMore: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMoreNotes: Boolean = false,
    val isSavingProfile: Boolean = false,
    val isUploadingAvatar: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val userRepo: UserRepository,
    private val noteRepo: NoteRepository,
    private val interactionRepo: InteractionRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProfileUiState())
    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    private val _loggedOut = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val loggedOut: SharedFlow<Unit> = _loggedOut.asSharedFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 2)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    init { refresh() }

    fun load() = refresh()

    fun refresh() {
        if (_uiState.value.isRefreshing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, error = null) }
            userRepo.me()
                .onSuccess { u ->
                    _uiState.update { it.copy(user = u, error = null) }
                    noteRepo.userNotes(u.id, cursor = null)
                        .onSuccess { page ->
                            _uiState.update {
                                it.copy(
                                    notes = page.list,
                                    notesNextCursor = page.nextCursor,
                                    notesHasMore = page.hasMore,
                                )
                            }
                        }
                }
                .onFailure { e -> _uiState.update { it.copy(error = e.message) } }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    fun loadMoreNotes() {
        val s = _uiState.value
        val uid = s.user?.id ?: return
        if (s.isRefreshing || s.isLoadingMoreNotes || !s.notesHasMore) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMoreNotes = true) }
            noteRepo.userNotes(uid, cursor = s.notesNextCursor)
                .onSuccess { page ->
                    _uiState.update {
                        it.copy(
                            notes = (it.notes + page.list).distinctBy { n -> n.id },
                            notesNextCursor = page.nextCursor,
                            notesHasMore = page.hasMore,
                        )
                    }
                }
            _uiState.update { it.copy(isLoadingMoreNotes = false) }
        }
    }

    fun updateProfile(nickname: String, bio: String) {
        if (_uiState.value.isSavingProfile) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingProfile = true) }
            userRepo.updateProfile(nickname = nickname.trim(), bio = bio.trim())
                .onSuccess { u ->
                    _uiState.update { it.copy(user = u) }
                    _toasts.emit("资料已更新")
                }
                .onFailure { e -> _toasts.emit("保存失败：${e.message}") }
            _uiState.update { it.copy(isSavingProfile = false) }
        }
    }

    fun uploadAvatar(contentResolver: ContentResolver, uri: Uri) {
        if (_uiState.value.isUploadingAvatar) return
        viewModelScope.launch {
            _uiState.update { it.copy(isUploadingAvatar = true) }
            val bytes = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            if (bytes == null) {
                _uiState.update { it.copy(isUploadingAvatar = false) }
                _toasts.emit("读取头像图片失败")
                return@launch
            }
            userRepo.uploadAndSaveAvatar(bytes, "avatar_${System.currentTimeMillis()}.jpg")
                .onSuccess { u ->
                    _uiState.update { it.copy(user = u) }
                    _toasts.emit("头像已更新")
                }
                .onFailure { e -> _toasts.emit("头像更新失败：${e.message}") }
            _uiState.update { it.copy(isUploadingAvatar = false) }
        }
    }

    fun toggleLike(noteId: Long) {
        val target = !(_uiState.value.notes.firstOrNull { it.id == noteId }?.liked ?: return)
        val delta = if (target) 1L else -1L
        _uiState.update { s ->
            s.copy(
                notes = s.notes.map { n ->
                    if (n.id == noteId) n.copy(liked = target, likeCount = (n.likeCount + delta).coerceAtLeast(0L))
                    else n
                },
            )
        }
        viewModelScope.launch {
            interactionRepo.setLiked(noteId, target).onFailure {
                _uiState.update { s ->
                    s.copy(
                        notes = s.notes.map { n ->
                            if (n.id == noteId) n.copy(liked = !target, likeCount = (n.likeCount - delta).coerceAtLeast(0L))
                            else n
                        },
                    )
                }
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            userRepo.logout()
            _loggedOut.emit(Unit)
        }
    }
}
