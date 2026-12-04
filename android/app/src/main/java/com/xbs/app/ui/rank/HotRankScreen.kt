package com.xbs.app.ui.rank

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import com.xbs.app.data.api.dto.NoteDto
import com.xbs.app.data.api.dto.authorDisplayName
import com.xbs.app.navigation.Routes
import com.xbs.app.ui.common.EmptyStateView
import com.xbs.app.ui.common.UserAvatar
import com.xbs.app.ui.common.formatCount
import com.xbs.app.ui.theme.XbsColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HotRankScreen(
    navController: NavHostController,
    vm: HotRankViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(XbsColors.CanvasBg),
    ) {
        // 渐变热榜 Hero 头部
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFFFF2442), Color(0xFFFF6B4A)),
                    ),
                )
                .statusBarsPadding()
                .padding(horizontal = 18.dp, vertical = 18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = Color(0x33FFFFFF),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.LocalFireDepartment,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = "24小时热榜",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "点赞 · 评论 · 收藏 实时时间衰减排行",
                        fontSize = 12.sp,
                        color = Color(0xE6FFFFFF),
                    )
                }
            }
        }

        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = vm::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                state.items.isEmpty() && state.isRefreshing -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = XbsColors.BrandRed)
                    }
                }
                state.items.isEmpty() && state.error != null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        EmptyStateView(
                            icon = Icons.Outlined.WifiOff,
                            title = "热榜加载失败",
                            subtitle = state.error,
                            actionLabel = "点击重试",
                            onAction = vm::refresh,
                        )
                    }
                }
                state.items.isEmpty() -> {
                    LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                                EmptyStateView(
                                    icon = Icons.Filled.LocalFireDepartment,
                                    title = "热榜暂无数据",
                                    subtitle = "快去点赞、评论或收藏喜欢的笔记吧",
                                )
                            }
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        itemsIndexed(state.items, key = { _, item -> item.id }) { index, note ->
                            HotRankCard(
                                rank = index + 1,
                                note = note,
                                onClick = { navController.navigate(Routes.detail(note.id)) },
                                onLikeClick = { vm.toggleLike(note.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HotRankCard(
    rank: Int,
    note: NoteDto,
    onClick: () -> Unit,
    onLikeClick: () -> Unit,
) {
    val badgeBg = when (rank) {
        1 -> XbsColors.RankGold
        2 -> XbsColors.RankSilver
        3 -> XbsColors.RankBronze
        else -> Color(0xFFF0F1F3)
    }
    val badgeFg = if (rank <= 3) Color.White else XbsColors.TextSecondary

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = XbsColors.CardWhite,
        border = BorderStroke(0.5.dp, XbsColors.DividerLight),
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "$rank",
                    color = badgeFg,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(10.dp))
            AsyncImage(
                model = note.coverUrl.ifBlank { note.images.firstOrNull() },
                contentDescription = note.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(88.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(XbsColors.ImagePlaceholder),
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = note.title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    UserAvatar(
                        avatarUrl = note.author?.avatarUrl.orEmpty(),
                        displayName = note.authorDisplayName,
                        userId = note.userId,
                        size = 18.dp,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = note.authorDisplayName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = XbsColors.TextSecondary,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onLikeClick,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (note.liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = "点赞",
                            tint = if (note.liked) XbsColors.BrandRed else XbsColors.TextMuted,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = formatCount(note.likeCount),
                            fontSize = 11.5.sp,
                            color = if (note.liked) XbsColors.BrandRed else XbsColors.TextSecondary,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.ChatBubbleOutline,
                            contentDescription = "评论",
                            tint = XbsColors.TextMuted,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = formatCount(note.commentCount),
                            fontSize = 11.5.sp,
                            color = XbsColors.TextSecondary,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.StarBorder,
                            contentDescription = "收藏",
                            tint = XbsColors.TextMuted,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(
                            text = formatCount(note.collectCount),
                            fontSize = 11.5.sp,
                            color = XbsColors.TextSecondary,
                        )
                    }
                }
            }
        }
    }
}
