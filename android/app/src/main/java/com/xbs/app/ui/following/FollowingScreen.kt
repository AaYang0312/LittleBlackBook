package com.xbs.app.ui.following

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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.xbs.app.ui.common.formatRelativeTime
import com.xbs.app.ui.theme.XbsColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowingScreen(
    navController: NavHostController,
    vm: FollowingViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    val shouldLoadMore by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 3
        }
    }
    LaunchedEffect(shouldLoadMore) { if (shouldLoadMore) vm.loadMore() }

    Scaffold(
        contentWindowInsets = WindowInsets.statusBars,
        containerColor = XbsColors.CanvasBg,
        topBar = {
            Column(Modifier.background(Color.White)) {
                CenterAlignedTopAppBar(
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Color.White),
                    title = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "关注",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = XbsColors.TextPrimary,
                            )
                            Box(
                                modifier = Modifier
                                    .padding(top = 3.dp)
                                    .width(22.dp)
                                    .height(2.5.dp)
                                    .background(XbsColors.BrandRed, RoundedCornerShape(2.dp)),
                            )
                        }
                    },
                )
                HorizontalDivider(thickness = 0.5.dp, color = XbsColors.DividerLight)
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = vm::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.items.isEmpty() && state.isRefreshing) {
                    item {
                        Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = XbsColors.BrandRed)
                        }
                    }
                } else if (state.items.isEmpty() && state.error != null) {
                    item {
                        Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                            EmptyStateView(
                                icon = Icons.Outlined.WifiOff,
                                title = "关注流加载失败",
                                subtitle = state.error,
                                actionLabel = "点击重试",
                                onAction = vm::refresh,
                            )
                        }
                    }
                } else if (state.items.isEmpty()) {
                    item {
                        Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                            EmptyStateView(
                                icon = Icons.Outlined.Group,
                                title = "还没有关注动态",
                                subtitle = "关注感兴趣的作者，第一时间看到TA的分享",
                                actionLabel = "去发现页逛逛",
                                onAction = { navController.navigate(Routes.DISCOVER) { launchSingleTop = true } },
                            )
                        }
                    }
                } else {
                    items(state.items, key = { it.id }) { note ->
                        FollowingFeedCard(
                            note = note,
                            onClick = { navController.navigate(Routes.detail(note.id)) },
                            onLikeClick = { vm.toggleLike(note.id) },
                            onCollectClick = { vm.toggleCollect(note.id) },
                        )
                    }
                    item {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            when {
                                state.isLoadingMore -> CircularProgressIndicator(
                                    color = XbsColors.BrandRed,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp),
                                )
                                state.loadMoreError -> TextButton(onClick = vm::loadMore) {
                                    Text("加载失败，点击重试", color = XbsColors.BrandRed)
                                }
                                !state.hasMore -> Text(
                                    "— 已经到底啦 —",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = XbsColors.TextMuted,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FollowingFeedCard(
    note: NoteDto,
    onClick: () -> Unit,
    onLikeClick: () -> Unit,
    onCollectClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = XbsColors.CardWhite,
        border = BorderStroke(0.5.dp, XbsColors.DividerLight),
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                UserAvatar(
                    avatarUrl = note.author?.avatarUrl.orEmpty(),
                    displayName = note.authorDisplayName,
                    userId = note.userId,
                    size = 34.dp,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = note.authorDisplayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val timeLabel = formatRelativeTime(note.createdAt)
                    if (timeLabel.isNotBlank()) {
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = XbsColors.TextMuted,
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.25f)
                    .background(XbsColors.ImagePlaceholder),
            ) {
                AsyncImage(
                    model = note.coverUrl.ifBlank { note.images.firstOrNull() },
                    contentDescription = note.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
                if (note.images.size > 1) {
                    Surface(
                        color = Color(0x7A000000),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Collections,
                                contentDescription = "多图",
                                tint = Color.White,
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "${note.images.size}",
                                color = Color.White,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }

            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Text(
                    text = note.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (note.content.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = note.content,
                        style = MaterialTheme.typography.bodySmall,
                        color = XbsColors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(thickness = 0.5.dp, color = XbsColors.DividerLight)
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically,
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
                            tint = if (note.liked) XbsColors.BrandRed else XbsColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = formatCount(note.likeCount),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (note.liked) XbsColors.BrandRed else XbsColors.TextSecondary,
                        )
                    }
                    Row(
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onCollectClick,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (note.collected) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            contentDescription = "收藏",
                            tint = if (note.collected) XbsColors.CollectGold else XbsColors.TextSecondary,
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = formatCount(note.collectCount),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (note.collected) XbsColors.CollectGold else XbsColors.TextSecondary,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.ChatBubbleOutline,
                            contentDescription = "评论",
                            tint = XbsColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = formatCount(note.commentCount),
                            style = MaterialTheme.typography.labelMedium,
                            color = XbsColors.TextSecondary,
                        )
                    }
                }
            }
        }
    }
}
