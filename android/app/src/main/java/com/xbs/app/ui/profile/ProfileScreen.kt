package com.xbs.app.ui.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.xbs.app.navigation.Routes
import com.xbs.app.ui.common.EmptyStateView
import com.xbs.app.ui.common.NoteCard
import com.xbs.app.ui.common.UserAvatar
import com.xbs.app.ui.theme.XbsColors

private val RATIOS = listOf(0.8f, 1.0f, 1.25f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    navController: NavHostController,
    vm: ProfileViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val gridState = rememberLazyStaggeredGridState()

    var showEditDialog by remember { mutableStateOf(false) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var editNickname by remember { mutableStateOf("") }
    var editBio by remember { mutableStateOf("") }

    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) vm.uploadAvatar(context.contentResolver, uri) }

    LaunchedEffect(Unit) {
        vm.loggedOut.collect {
            navController.navigate(Routes.LOGIN) { popUpTo(0) { inclusive = true } }
        }
    }
    LaunchedEffect(Unit) { vm.toasts.collect { snackbar.showSnackbar(it) } }

    // 发布或删除笔记回来后自动刷新
    val published = navController.currentBackStackEntry
        ?.savedStateHandle?.getStateFlow("published", false)
        ?.collectAsStateWithLifecycle()
    LaunchedEffect(published?.value) {
        if (published?.value == true) {
            vm.refresh()
            navController.currentBackStackEntry?.savedStateHandle?.set("published", false)
        }
    }
    val deleted = navController.currentBackStackEntry
        ?.savedStateHandle?.getStateFlow("deleted", false)
        ?.collectAsStateWithLifecycle()
    LaunchedEffect(deleted?.value) {
        if (deleted?.value == true) {
            vm.refresh()
            navController.currentBackStackEntry?.savedStateHandle?.set("deleted", false)
        }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val info = gridState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 3
        }
    }
    LaunchedEffect(shouldLoadMore) { if (shouldLoadMore) vm.loadMoreNotes() }

    if (showEditDialog) {
        AlertDialog(
            onDismissRequest = { showEditDialog = false },
            title = { Text("编辑资料", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = editNickname,
                        onValueChange = { editNickname = it },
                        label = { Text("昵称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = editBio,
                        onValueChange = { editBio = it },
                        label = { Text("个人简介") },
                        minLines = 3,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showEditDialog = false
                        vm.updateProfile(editNickname, editBio)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = XbsColors.BrandRed),
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showEditDialog = false }) { Text("取消") }
            },
        )
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("退出登录") },
            text = { Text("确定要退出当前账号吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutDialog = false
                        vm.logout()
                    },
                ) { Text("退出", color = XbsColors.BrandRed, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) { Text("取消") }
            },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = XbsColors.CanvasBg,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = vm::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Fixed(2),
                state = gridState,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalItemSpacing = 8.dp,
                contentPadding = PaddingValues(bottom = 16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    val user = state.user
                    val displayName = user?.nickname?.ifBlank { user.username } ?: "..."
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color(0xFFFFE4E8), Color.White),
                                    ),
                                )
                                .statusBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 20.dp),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(76.dp)
                                            .clickable(enabled = !state.isUploadingAvatar) {
                                                avatarPicker.launch(
                                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                                )
                                            },
                                    ) {
                                        UserAvatar(
                                            avatarUrl = user?.avatarUrl.orEmpty(),
                                            displayName = displayName,
                                            userId = user?.id ?: 0L,
                                            size = 76.dp,
                                        )
                                        if (state.isUploadingAvatar) {
                                            Box(
                                                modifier = Modifier
                                                    .matchParentSize()
                                                    .clip(CircleShape)
                                                    .background(Color(0x66000000)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                CircularProgressIndicator(
                                                    color = Color.White,
                                                    strokeWidth = 2.dp,
                                                    modifier = Modifier.size(24.dp),
                                                )
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .background(Color.White)
                                                .border(1.dp, XbsColors.DividerLight, CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.CameraAlt,
                                                contentDescription = "更换头像",
                                                tint = XbsColors.TextPrimary,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(16.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = displayName,
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = "@${user?.username ?: ""}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = XbsColors.TextMuted,
                                        )
                                        Spacer(Modifier.height(8.dp))
                                        Surface(
                                            color = XbsColors.InputFill,
                                            shape = RoundedCornerShape(10.dp),
                                        ) {
                                            Text(
                                                text = "${state.notes.size} 篇笔记",
                                                fontSize = 11.5.sp,
                                                color = XbsColors.TextSecondary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    text = user?.bio?.takeIf { it.isNotBlank() } ?: "还没有简介，点击编辑资料介绍一下自己吧",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (user?.bio.isNullOrBlank()) XbsColors.TextMuted else XbsColors.TextSecondary,
                                )
                                state.error?.let { err ->
                                    Spacer(Modifier.height(8.dp))
                                    Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                }
                                Spacer(Modifier.height(16.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            editNickname = user?.nickname.orEmpty()
                                            editBio = user?.bio.orEmpty()
                                            showEditDialog = true
                                        },
                                        shape = RoundedCornerShape(20.dp),
                                        border = BorderStroke(1.dp, XbsColors.DividerLight),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                        modifier = Modifier.height(34.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = null,
                                            tint = XbsColors.TextPrimary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text("编辑资料", fontSize = 12.5.sp, color = XbsColors.TextPrimary)
                                    }
                                    OutlinedButton(
                                        onClick = { showLogoutDialog = true },
                                        shape = RoundedCornerShape(20.dp),
                                        border = BorderStroke(1.dp, XbsColors.DividerLight),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                        modifier = Modifier.height(34.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.Logout,
                                            contentDescription = null,
                                            tint = XbsColors.TextSecondary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text("退出登录", fontSize = 12.5.sp, color = XbsColors.TextSecondary)
                                    }
                                }
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = XbsColors.DividerLight)
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "我的笔记",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = XbsColors.TextPrimary,
                            )
                            Spacer(Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .width(26.dp)
                                    .height(2.5.dp)
                                    .background(XbsColors.BrandRed, RoundedCornerShape(2.dp)),
                            )
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = XbsColors.DividerLight)
                    }
                }

                if (state.notes.isEmpty() && !state.isRefreshing) {
                    item(span = StaggeredGridItemSpan.FullLine) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            EmptyStateView(
                                icon = Icons.AutoMirrored.Outlined.NoteAdd,
                                title = "还没有发布过笔记",
                                subtitle = "记录你的第一个精彩瞬间吧",
                                actionLabel = "去发布",
                                onAction = { navController.navigate(Routes.PUBLISH) },
                            )
                        }
                    }
                } else {
                    items(state.notes, key = { it.id }) { note ->
                        NoteCard(
                            note = note,
                            aspectRatio = RATIOS[((note.id % 3) + 3).toInt() % 3],
                            onClick = { navController.navigate(Routes.detail(note.id)) },
                            onLikeClick = { vm.toggleLike(note.id) },
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    item(span = StaggeredGridItemSpan.FullLine) {
                        Box(
                            Modifier.fillMaxWidth().padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            when {
                                state.isLoadingMoreNotes -> CircularProgressIndicator(
                                    color = XbsColors.BrandRed,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp),
                                )
                                !state.notesHasMore -> Text(
                                    "— 已显示全部笔记 —",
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
