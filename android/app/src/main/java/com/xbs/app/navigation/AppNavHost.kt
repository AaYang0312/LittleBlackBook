package com.xbs.app.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.xbs.app.ui.auth.LoginScreen
import com.xbs.app.ui.auth.RegisterScreen
import com.xbs.app.ui.detail.DetailScreen
import com.xbs.app.ui.discover.DiscoverScreen
import com.xbs.app.ui.following.FollowingScreen
import com.xbs.app.ui.profile.ProfileScreen
import com.xbs.app.ui.publish.PublishScreen
import com.xbs.app.ui.rank.HotRankScreen
import com.xbs.app.ui.theme.XbsColors

@Composable
fun AppNavHost(navController: NavHostController, startDestination: String) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    fun navigateTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = XbsColors.CanvasBg,
        bottomBar = {
            if (currentRoute in Routes.TAB_ROUTES) {
                XbsBottomBar(
                    currentRoute = currentRoute,
                    onSelectTab = ::navigateTab,
                    onPublishClick = { navController.navigate(Routes.PUBLISH) },
                )
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.padding(padding),
        ) {
            composable(Routes.LOGIN) { LoginScreen(navController) }
            composable(Routes.REGISTER) { RegisterScreen(navController) }
            composable(Routes.DISCOVER) { DiscoverScreen(navController) }
            composable(Routes.FOLLOWING) { FollowingScreen(navController) }
            composable(Routes.HOT_RANK) { HotRankScreen(navController) }
            composable(Routes.PROFILE) { ProfileScreen(navController) }
            composable(Routes.PUBLISH) { PublishScreen(navController) }
            composable(
                route = Routes.DETAIL,
                arguments = listOf(navArgument(Routes.ARG_NOTE_ID) { type = NavType.LongType }),
            ) { entry ->
                DetailScreen(
                    noteId = entry.arguments?.getLong(Routes.ARG_NOTE_ID) ?: 0L,
                    navController = navController,
                )
            }
        }
    }
}

@Composable
private fun XbsBottomBar(
    currentRoute: String?,
    onSelectTab: (String) -> Unit,
    onPublishClick: () -> Unit,
) {
    Surface(
        color = Color.White,
        shadowElevation = 4.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
            HorizontalDivider(thickness = 0.5.dp, color = XbsColors.DividerLight)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                BottomTabItem(
                    label = "发现",
                    selected = currentRoute == Routes.DISCOVER,
                    selectedIcon = Icons.Filled.Explore,
                    unselectedIcon = Icons.Outlined.Explore,
                    onClick = { onSelectTab(Routes.DISCOVER) },
                )
                BottomTabItem(
                    label = "关注",
                    selected = currentRoute == Routes.FOLLOWING,
                    selectedIcon = Icons.Filled.Favorite,
                    unselectedIcon = Icons.Outlined.FavoriteBorder,
                    onClick = { onSelectTab(Routes.FOLLOWING) },
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 44.dp, height = 32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(XbsColors.BrandRed)
                            .clickable(onClick = onPublishClick),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = "发布",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                BottomTabItem(
                    label = "热榜",
                    selected = currentRoute == Routes.HOT_RANK,
                    selectedIcon = Icons.Filled.LocalFireDepartment,
                    unselectedIcon = Icons.Outlined.LocalFireDepartment,
                    onClick = { onSelectTab(Routes.HOT_RANK) },
                )
                BottomTabItem(
                    label = "我的",
                    selected = currentRoute == Routes.PROFILE,
                    selectedIcon = Icons.Filled.Person,
                    unselectedIcon = Icons.Outlined.Person,
                    onClick = { onSelectTab(Routes.PROFILE) },
                )
            }
        }
    }
}

@Composable
private fun RowScope.BottomTabItem(
    label: String,
    selected: Boolean,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    onClick: () -> Unit,
) {
    val tint = if (selected) XbsColors.TextPrimary else XbsColors.TextMuted
    Column(
        modifier = Modifier
            .weight(1f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = if (selected) selectedIcon else unselectedIcon,
            contentDescription = label,
            tint = if (selected && label == "热榜") XbsColors.BrandRed else tint,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = tint,
        )
    }
}
