package com.xbs.app.ui.publish

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import com.xbs.app.ui.theme.XbsColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PublishScreen(
    navController: NavHostController,
    vm: PublishViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_IMAGES),
    ) { uris -> if (uris.isNotEmpty()) vm.addImages(uris) }

    LaunchedEffect(Unit) {
        vm.published.collect {
            navController.previousBackStackEntry?.savedStateHandle?.set("published", true)
            navController.popBackStack()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.statusBars,
        containerColor = Color.White,
        topBar = {
            Column {
                CenterAlignedTopAppBar(
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Color.White),
                    title = { Text("发布笔记", fontSize = 17.sp, fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        Button(
                            onClick = { vm.publish(context.contentResolver, title, content) },
                            enabled = !state.isPublishing,
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = XbsColors.BrandRed),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            modifier = Modifier.padding(end = 12.dp).height(32.dp),
                        ) {
                            Text("发布", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    },
                )
                HorizontalDivider(thickness = 0.5.dp, color = XbsColors.DividerLight)
                if (state.isPublishing) {
                    val progress = if (state.uris.isEmpty()) 0f else state.uploadedCount.toFloat() / state.uris.size
                    LinearProgressIndicator(
                        progress = { progress },
                        color = XbsColors.BrandRed,
                        trackColor = XbsColors.BrandRedSoft,
                        modifier = Modifier.fillMaxWidth().height(3.dp),
                    )
                }
            }
        },
        bottomBar = {
            Surface(color = Color.White) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .imePadding()
                        .navigationBarsPadding(),
                ) {
                    HorizontalDivider(thickness = 0.5.dp, color = XbsColors.DividerLight)
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Button(
                            onClick = { vm.publish(context.contentResolver, title, content) },
                            enabled = !state.isPublishing,
                            shape = RoundedCornerShape(25.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = XbsColors.BrandRed),
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Text(
                                text = if (state.isPublishing) "正在上传 ${state.uploadedCount}/${state.uris.size}..." else "发布笔记",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            val rows = ((state.uris.size + if (state.uris.size < MAX_IMAGES) 1 else 0) + 2) / 3
            val gridHeight = (rows.coerceAtLeast(1) * 116).dp
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                userScrollEnabled = false,
                modifier = Modifier.fillMaxWidth().height(gridHeight),
            ) {
                items(state.uris, key = { it.toString() }) { uri ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(XbsColors.ImagePlaceholder),
                    ) {
                        AsyncImage(
                            model = uri,
                            contentDescription = "已选图片",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize(),
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(Color(0x99000000))
                                .clickable(enabled = !state.isPublishing) { vm.removeImage(uri) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "移除图片",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
                if (state.uris.size < MAX_IMAGES) {
                    item {
                        Surface(
                            onClick = {
                                if (!state.isPublishing) {
                                    picker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                    )
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = XbsColors.InputFill,
                            border = BorderStroke(1.dp, XbsColors.DividerLight),
                            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AddPhotoAlternate,
                                    contentDescription = "添加图片",
                                    tint = XbsColors.TextMuted,
                                    modifier = Modifier.size(28.dp),
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "添加图片\n${state.uris.size}/$MAX_IMAGES",
                                    fontSize = 11.sp,
                                    color = XbsColors.TextMuted,
                                    textAlign = TextAlign.Center,
                                    lineHeight = 14.sp,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Box(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                if (title.isEmpty()) {
                    Text(
                        text = "填写标题会有更多赞哦~",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = XbsColors.TextMuted,
                    )
                }
                BasicTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = XbsColors.TextPrimary,
                    ),
                    cursorBrush = SolidColor(XbsColors.BrandRed),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(thickness = 0.5.dp, color = XbsColors.DividerLight)
            Spacer(Modifier.height(14.dp))

            Box(Modifier.fillMaxWidth().height(160.dp)) {
                if (content.isEmpty()) {
                    Text(
                        text = "添加正文，分享你的真实体验或想法...",
                        fontSize = 15.sp,
                        color = XbsColors.TextMuted,
                    )
                }
                BasicTextField(
                    value = content,
                    onValueChange = { content = it },
                    textStyle = TextStyle(
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                        color = XbsColors.TextPrimary,
                    ),
                    cursorBrush = SolidColor(XbsColors.BrandRed),
                    modifier = Modifier.fillMaxSize(),
                )
            }

            state.error?.let { err ->
                Spacer(Modifier.height(12.dp))
                Surface(
                    color = XbsColors.BrandRedSoft,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = err,
                        color = XbsColors.BrandRed,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}
