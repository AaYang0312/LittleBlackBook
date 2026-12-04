package com.xbs.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

private val AvatarPalette = listOf(
    Color(0xFFFFE4E6),
    Color(0xFFFEF3C7),
    Color(0xFFD1FAE5),
    Color(0xFFDBEAFE),
    Color(0xFFEDE9FE),
    Color(0xFFFCE7F3),
)

private val AvatarTextPalette = listOf(
    Color(0xFFE11D48),
    Color(0xFFD97706),
    Color(0xFF059669),
    Color(0xFF2563EB),
    Color(0xFF7C3AED),
    Color(0xFFDB2777),
)

@Composable
fun UserAvatar(
    avatarUrl: String,
    displayName: String,
    userId: Long,
    size: Dp = 32.dp,
    modifier: Modifier = Modifier,
) {
    val borderMod = modifier
        .size(size)
        .clip(CircleShape)
        .border(0.5.dp, Color(0x14000000), CircleShape)

    if (avatarUrl.isNotBlank()) {
        AsyncImage(
            model = avatarUrl,
            contentDescription = displayName,
            contentScale = ContentScale.Crop,
            modifier = borderMod.background(Color(0xFFF0F1F3)),
        )
    } else {
        val idx = stableAvatarColorIndex(userId, AvatarPalette.size)
        val initial = displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "U"
        val fontSize = (size.value * 0.42f).sp
        Box(
            modifier = borderMod.background(AvatarPalette[idx]),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = initial,
                color = AvatarTextPalette[idx],
                fontSize = fontSize,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
