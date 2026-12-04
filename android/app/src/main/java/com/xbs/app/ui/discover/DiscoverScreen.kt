package com.xbs.app.ui.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.xbs.app.navigation.Routes
import com.xbs.app.ui.common.EmptyStateView
import com.xbs.app.ui.common.NoteCard
import com.xbs.app.ui.theme.XbsColors

private val RATIOS = listOf(0.75f, 1.0f, 1.33f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    navController: NavHostController,
    vm: DiscoverViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val gridState = rememberLazyStaggeredGridState()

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
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 4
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
                                text = "发现",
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
                            title = "加载失败",
                            subtitle = state.error,
                            actionLabel = "点击重试",
                            onAction = vm::refresh,
                        )
                    }
                }
                state.items.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        EmptyStateView(
                            icon = Icons.Outlined.Explore,
                            title = "还没有发现内容",
                            subtitle = "发布第一篇精彩笔记吧",
                            actionLabel = "去发布",
                            onAction = { navController.navigate(Routes.PUBLISH) },
                        )
                    }
                }
                else -> {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(2),
                        state = gridState,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalItemSpacing = 8.dp,
                        contentPadding = PaddingValues(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.items, key = { it.id }) { note ->
                            NoteCard(
                                note = note,
                                aspectRatio = RATIOS[((note.id % 3) + 3).toInt() % 3],
                                onClick = { navController.navigate(Routes.detail(note.id)) },
                                onLikeClick = { vm.toggleLike(note.id) },
                            )
                        }
                        item(span = StaggeredGridItemSpan.FullLine) {
                            Box(
                                Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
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
}
