package com.xbs.app.ui.common

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

fun formatCount(count: Long): String {
    if (count <= 0L) return "0"
    if (count < 10_000L) return count.toString()
    val wan = count / 10_000.0
    val formatted = String.format("%.1f", wan).removeSuffix(".0")
    return "${formatted}万"
}

private val DATE_FMT = DateTimeFormatter.ofPattern("MM-dd")

fun formatRelativeTime(iso: String): String {
    if (iso.isBlank()) return ""
    val instant = runCatching { OffsetDateTime.parse(iso).toInstant() }
        .recoverCatching { Instant.parse(iso) }
        .getOrNull() ?: return ""
    val diffSec = (Instant.now().epochSecond - instant.epochSecond).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "刚刚"
        diffSec < 3600L -> "${diffSec / 60L}分钟前"
        diffSec < 86_400L -> "${diffSec / 3600L}小时前"
        diffSec < 7 * 86_400L -> "${diffSec / 86_400L}天前"
        else -> instant.atZone(ZoneId.systemDefault()).format(DATE_FMT)
    }
}

fun stableAvatarColorIndex(userId: Long, paletteSize: Int): Int {
    if (paletteSize <= 0) return 0
    return (abs(userId) % paletteSize).toInt()
}
