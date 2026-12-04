package com.xbs.app.ui.rank

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xbs.app.data.api.dto.NoteDto
import com.xbs.app.data.repository.InteractionRepository
import com.xbs.app.data.repository.RankRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HotRankUiState(
    val items: List<NoteDto> = emptyList(),
    val isRefreshing: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class HotRankViewModel @Inject constructor(
    private val rankRepo: RankRepository,
    private val interactionRepo: InteractionRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HotRankUiState())
    val uiState: StateFlow<HotRankUiState> = _uiState.asStateFlow()

    init { refresh() }

    fun refresh() {
        if (_uiState.value.isRefreshing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, error = null) }
            rankRepo.hot(size = 20)
                .onSuccess { list ->
                    _uiState.update { it.copy(items = list, error = null) }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(error = if (it.items.isEmpty()) (e.message ?: "热榜加载失败") else null)
                    }
                }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    fun toggleLike(noteId: Long) {
        val target = !(_uiState.value.items.firstOrNull { it.id == noteId }?.liked ?: return)
        val delta = if (target) 1L else -1L
        _uiState.update { s ->
            s.copy(
                items = s.items.map { n ->
                    if (n.id == noteId) n.copy(liked = target, likeCount = (n.likeCount + delta).coerceAtLeast(0L))
                    else n
                },
            )
        }
        viewModelScope.launch {
            interactionRepo.setLiked(noteId, target).onFailure {
                _uiState.update { s ->
                    s.copy(
                        items = s.items.map { n ->
                            if (n.id == noteId) n.copy(liked = !target, likeCount = (n.likeCount - delta).coerceAtLeast(0L))
                            else n
                        },
                    )
                }
            }
        }
    }
}
