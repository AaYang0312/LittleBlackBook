package com.xbs.app.ui.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import com.xbs.app.data.api.dto.CommentDto
import com.xbs.app.data.api.dto.authorDisplayName
import com.xbs.app.data.api.dto.replyToDisplayName
import com.xbs.app.ui.common.EmptyStateView
import com.xbs.app.ui.common.UserAvatar
import com.xbs.app.ui.common.formatCount
import com.xbs.app.ui.common.formatRelativeTime
import com.xbs.app.ui.theme.XbsColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    noteId: Long,
    navController: NavHostController,
    vm: DetailViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var commentInput by remember { mutableStateOf("") }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(noteId) { vm.load() }
    LaunchedEffect(Unit) { vm.toasts.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) {
        vm.deleted.collect {
            navController.previousBackStackEntry?.savedStateHandle?.set("deleted", true)
            navController.popBackStack()
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除笔记") },
            text = { Text("确定要删除这篇笔记吗？删除后无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        vm.deleteNote()
                    },
                ) { Text("删除", color = XbsColors.BrandRed, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") }
            },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets.statusBars,
        containerColor = Color.White,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White),
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    title = {
                        val note = state.note
                        if (note != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                UserAvatar(
                                    avatarUrl = note.author?.avatarUrl.orEmpty(),
                                    displayName = note.authorDisplayName,
                                    userId = note.userId,
                                    size = 30.dp,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = note.authorDisplayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Text("笔记详情", style = MaterialTheme.typography.titleMedium)
                        }
                    },
                    actions = {
                        val note = state.note
                        if (note != null) {
                            val isOwner = state.currentUserId != null && state.currentUserId == note.userId
                            if (isOwner) {
                                IconButton(
                                    onClick = { showDeleteConfirm = true },
                                    enabled = !state.isDeleting,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "删除笔记",
                                        tint = XbsColors.TextSecondary,
                                    )
                                }
                            } else {
                                if (state.followed) {
                                    OutlinedButton(
                                        onClick = vm::toggleFollow,
                                        shape = RoundedCornerShape(20.dp),
                                        border = BorderStroke(1.dp, XbsColors.DividerLight),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                        modifier = Modifier.padding(end = 12.dp).height(30.dp),
                                    ) {
                                        Text("已关注", fontSize = 12.sp, color = XbsColors.TextSecondary)
                                    }
                                } else {
                                    Button(
                                        onClick = vm::toggleFollow,
                                        shape = RoundedCornerShape(20.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = XbsColors.BrandRed),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                                        modifier = Modifier.padding(end = 12.dp).height(30.dp),
                                    ) {
                                        Text("关注", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    },
                )
                HorizontalDivider(thickness = 0.5.dp, color = XbsColors.DividerLight)
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (state.note != null) {
                DetailBottomBar(
                    commentInput = commentInput,
                    onInputChange = { commentInput = it },
                    replyTarget = state.replyTarget,
                    onCancelReply = vm::cancelReply,
                    onSend = {
                        vm.sendComment(commentInput)
                        commentInput = ""
                    },
                    liked = state.liked,
                    likeCount = state.likeCount,
                    onToggleLike = vm::toggleLike,
                    collected = state.collected,
                    collectCount = state.collectCount,
                    onToggleCollect = vm::toggleCollect,
                    commentCount = state.commentCount,
                )
            }
        },
    ) { padding ->
        when {
            state.isLoading && state.note == null ->
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = XbsColors.BrandRed)
                }
            state.error != null && state.note == null ->
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    EmptyStateView(
                        icon = Icons.Outlined.WifiOff,
                        title = "加载失败",
                        subtitle = state.error,
                        actionLabel = "重试",
                        onAction = vm::load,
                    )
                }
            else -> {
                val note = state.note ?: return@Scaffold
                val listState = rememberLazyListState()
                val shouldLoadMoreComments by remember {
                    derivedStateOf {
                        val info = listState.layoutInfo
                        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                        info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 3
                    }
                }
                LaunchedEffect(shouldLoadMoreComments) { if (shouldLoadMoreComments) vm.loadMoreComments() }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(padding),
                ) {
                    item {
                        val imgs = note.images.ifEmpty { listOfNotNull(note.coverUrl.takeIf { it.isNotBlank() }) }
                        val pageCount = imgs.size.coerceAtLeast(1)
                        val pagerState = rememberPagerState(pageCount = { pageCount })
                        Column {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(380.dp)
                                    .background(XbsColors.ImagePlaceholder),
                            ) {
                                HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                                    AsyncImage(
                                        model = imgs.getOrNull(page),
                                        contentDescription = note.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                if (pageCount > 1) {
                                    Surface(
                                        color = Color(0x88000000),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                                    ) {
                                        Text(
                                            text = "${pagerState.currentPage + 1}/$pageCount",
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }
                            if (pageCount > 1) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    repeat(pageCount) { idx ->
                                        val selected = pagerState.currentPage == idx
                                        Box(
                                            modifier = Modifier
                                                .padding(horizontal = 3.dp)
                                                .size(if (selected) 7.dp else 5.dp)
                                                .clip(CircleShape)
                                                .background(if (selected) XbsColors.BrandRed else Color(0xFFD9DCE2)),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                            Text(
                                text = note.title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            if (note.content.isNotBlank()) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = note.content,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = XbsColors.TextPrimary,
                                )
                            }
                            val timeStr = formatRelativeTime(note.createdAt)
                            if (timeStr.isNotBlank()) {
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    text = "发布于 $timeStr",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = XbsColors.TextMuted,
                                )
                            }
                            Spacer(Modifier.height(14.dp))
                            HorizontalDivider(thickness = 0.5.dp, color = XbsColors.DividerLight)
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "共 ${state.commentCount} 条评论",
                                style = MaterialTheme.typography.titleSmall,
                                color = XbsColors.TextSecondary,
                            )
                        }
                    }

                    if (state.comments.isEmpty() && !state.isLoadingComments) {
                        item {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("还没有评论，快来抢沙发吧", style = MaterialTheme.typography.bodySmall, color = XbsColors.TextMuted)
                            }
                        }
                    }

                    items(state.comments, key = { it.id }) { comment ->
                        val loadedReplies = state.repliesByParent[comment.id].orEmpty()
                        val hasMoreReplies = state.repliesHasMore[comment.id] ?: (comment.replyCount > loadedReplies.size)
                        val isLoadingReplies = comment.id in state.loadingRepliesFor
                        CommentThreadItem(
                            comment = comment,
                            replies = loadedReplies,
                            hasMoreReplies = hasMoreReplies,
                            isLoadingReplies = isLoadingReplies,
                            onReplyClick = { vm.startReply(it) },
                            onLoadReplies = { vm.loadReplies(comment.id) },
                        )
                    }

                    item {
                        if (state.isLoadingComments) {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    color = XbsColors.BrandRed,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        } else {
                            Spacer(Modifier.height(24.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentThreadItem(
    comment: CommentDto,
    replies: List<CommentDto>,
    hasMoreReplies: Boolean,
    isLoadingReplies: Boolean,
    onReplyClick: (CommentDto) -> Unit,
    onLoadReplies: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onReplyClick(comment) },
            verticalAlignment = Alignment.Top,
        ) {
            UserAvatar(
                avatarUrl = comment.author?.avatarUrl.orEmpty(),
                displayName = comment.authorDisplayName,
                userId = comment.userId,
                size = 32.dp,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = comment.authorDisplayName,
                    fontSize = 12.sp,
                    color = XbsColors.TextSecondary,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = comment.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = XbsColors.TextPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val ts = formatRelativeTime(comment.createdAt)
                    if (ts.isNotBlank()) {
                        Text(ts, style = MaterialTheme.typography.labelSmall, color = XbsColors.TextMuted)
                        Spacer(Modifier.width(12.dp))
                    }
                    Text(
                        text = "回复",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = XbsColors.TextSecondary,
                    )
                }
            }
        }

        if (replies.isNotEmpty() || comment.replyCount > 0L) {
            Column(
                modifier = Modifier
                    .padding(start = 42.dp, top = 8.dp)
                    .fillMaxWidth()
                    .background(Color(0xFFF7F8FA), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                replies.forEach { reply ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onReplyClick(reply) },
                        verticalAlignment = Alignment.Top,
                    ) {
                        UserAvatar(
                            avatarUrl = reply.author?.avatarUrl.orEmpty(),
                            displayName = reply.authorDisplayName,
                            userId = reply.userId,
                            size = 22.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = reply.authorDisplayName,
                                fontSize = 11.5.sp,
                                color = XbsColors.TextSecondary,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = buildAnnotatedString {
                                    if (reply.replyTo > 0L) {
                                        withStyle(SpanStyle(color = XbsColors.TextMuted)) {
                                            append("回复 ")
                                        }
                                        withStyle(SpanStyle(color = XbsColors.TextSecondary, fontWeight = FontWeight.Medium)) {
                                            append("@${reply.replyToDisplayName} ")
                                        }
                                    }
                                    append(reply.content)
                                },
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = XbsColors.TextPrimary,
                            )
                            val rTs = formatRelativeTime(reply.createdAt)
                            if (rTs.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(rTs, style = MaterialTheme.typography.labelSmall, color = XbsColors.TextMuted)
                            }
                        }
                    }
                }

                if (isLoadingReplies) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            color = XbsColors.BrandRed,
                            strokeWidth = 1.5.dp,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("加载回复中...", fontSize = 11.5.sp, color = XbsColors.TextMuted)
                    }
                } else if (hasMoreReplies) {
                    val remaining = (comment.replyCount - replies.size).coerceAtLeast(0L)
                    val label = if (replies.isEmpty() && remaining > 0) {
                        "展开 $remaining 条回复 ▾"
                    } else {
                        "查看更多回复 ▾"
                    }
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFF476996),
                        modifier = Modifier.clickable(onClick = onLoadReplies),
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailBottomBar(
    commentInput: String,
    onInputChange: (String) -> Unit,
    replyTarget: ReplyTarget?,
    onCancelReply: () -> Unit,
    onSend: () -> Unit,
    liked: Boolean,
    likeCount: Long,
    onToggleLike: () -> Unit,
    collected: Boolean,
    collectCount: Long,
    onToggleCollect: () -> Unit,
    commentCount: Long,
) {
    Surface(
        color = Color.White,
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding(),
        ) {
            HorizontalDivider(thickness = 0.5.dp, color = XbsColors.DividerLight)
            if (replyTarget != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(XbsColors.BrandRedSoft)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "正在回复 @${replyTarget.replyToName}",
                        fontSize = 12.sp,
                        color = XbsColors.BrandRed,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "取消回复",
                        tint = XbsColors.BrandRed,
                        modifier = Modifier.size(16.dp).clickable(onClick = onCancelReply),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .background(XbsColors.InputFill, RoundedCornerShape(19.dp))
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (commentInput.isEmpty()) {
                        Text(
                            text = if (replyTarget != null) "回复 @${replyTarget.replyToName}..." else "说点什么...",
                            fontSize = 13.5.sp,
                            color = XbsColors.TextMuted,
                        )
                    }
                    BasicTextField(
                        value = commentInput,
                        onValueChange = onInputChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = XbsColors.TextPrimary),
                        cursorBrush = SolidColor(XbsColors.BrandRed),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (commentInput.isNotBlank()) {
                    Button(
                        onClick = onSend,
                        shape = RoundedCornerShape(19.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = XbsColors.BrandRed),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("发送", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier.clickable(onClick = onToggleLike),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                contentDescription = "点赞",
                                tint = if (liked) XbsColors.BrandRed else XbsColors.TextPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = formatCount(likeCount),
                                fontSize = 12.sp,
                                color = if (liked) XbsColors.BrandRed else XbsColors.TextPrimary,
                            )
                        }
                        Row(
                            modifier = Modifier.clickable(onClick = onToggleCollect),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (collected) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                contentDescription = "收藏",
                                tint = if (collected) XbsColors.CollectGold else XbsColors.TextPrimary,
                                modifier = Modifier.size(23.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = formatCount(collectCount),
                                fontSize = 12.sp,
                                color = if (collected) XbsColors.CollectGold else XbsColors.TextPrimary,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.ChatBubbleOutline,
                                contentDescription = "评论",
                                tint = XbsColors.TextPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = formatCount(commentCount),
                                fontSize = 12.sp,
                                color = XbsColors.TextPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}
