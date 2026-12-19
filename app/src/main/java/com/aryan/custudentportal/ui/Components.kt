package com.aryan.custudentportal.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aryan.custudentportal.data.AttendanceRecord
import com.aryan.custudentportal.data.BACKUP_IMPORT_SOURCE
import com.aryan.custudentportal.data.ImportSource
import com.aryan.custudentportal.data.SyncLog
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun PortalCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    var m = modifier.clip(shape).background(MaterialTheme.colorScheme.surface)
        .border(1.dp, MaterialTheme.colorScheme.outline, shape)
    if (onClick != null) {
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val scale by animateFloatAsState(if (pressed) 0.98f else 1f, spring(stiffness = Spring.StiffnessMedium), label = "press")
        m = m.scale(scale).clickable(interaction, null) { onClick() }
    }
    Column(m.padding(18.dp), content = content)
}

@Composable
fun Pill(
    text: String, color: Color, modifier: Modifier = Modifier,
    containerColor: Color = color.copy(alpha = 0.16f)
) {
    Box(modifier.clip(RoundedCornerShape(50)).background(containerColor).padding(horizontal = 10.dp, vertical = 5.dp)) {
        Text(text, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

fun statusColor(percent: Double, target: Int): Color = when {
    percent >= target + 5 -> Palette.Green
    percent >= target -> Palette.Orange
    else -> Palette.Red
}

/** Animated attendance ring with target tick. */
@Composable
fun PercentRing(
    percent: Double, target: Int, size: Int = 76, arcColor: Color? = null, trackColor: Color? = null
) {
    val animated by animateFloatAsState(percent.toFloat(), tween(900, easing = FastOutSlowInEasing), label = "ring")
    val color = arcColor ?: statusColor(percent, target)
    val track = trackColor ?: MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.size(size.dp).semantics { contentDescription = "Attendance ${percent.toInt()} percent, target $target percent" },
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 7.dp.toPx(); val inset = stroke / 2 + 2.dp.toPx()
            val arcSize = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            drawArc(track, -90f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(color, -90f, 360f * (animated / 100f).coerceIn(0f, 1f), false, Offset(inset, inset), arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round))
            // target tick
            val ang = Math.toRadians(-90.0 + 360.0 * target / 100.0)
            val cx = this.size.width / 2; val cy = this.size.height / 2; val r = this.size.width / 2 - inset
            drawLine(Color.White.copy(alpha = 0.85f),
                Offset(cx + (r - stroke * 0.8f) * cos(ang).toFloat(), cy + (r - stroke * 0.8f) * sin(ang).toFloat()),
                Offset(cx + (r + stroke * 0.8f) * cos(ang).toFloat(), cy + (r + stroke * 0.8f) * sin(ang).toFloat()),
                strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
        }
        Text("${percent.toInt()}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

private const val ATTENDANCE_HISTORY_SLOTS = 5
private val attendanceHistoryDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

private fun officialRecordDate(value: String): LocalDate? = try {
    LocalDate.parse(value)
} catch (_: DateTimeParseException) {
    null
}

/** Use only the separately loaded CUIMS dated attendance record flow here. */
internal fun recentOfficialAttendanceBySubject(officialHistory: List<AttendanceRecord>): Map<Long, List<AttendanceRecord>> =
    officialHistory.mapNotNull { record -> officialRecordDate(record.date)?.let { it to record } }
        .groupBy { it.second.subjectId }
        .mapValues { (_, dates) ->
            // Stable sorting keeps the portal session order for equal dates.
            dates.sortedByDescending { it.first }
                .take(ATTENDANCE_HISTORY_SLOTS)
                .map { it.second }
        }

internal fun officialAttendanceStatusLabel(status: String): String = when (status) {
    "P" -> "Present"
    "A" -> "Absent"
    "L" -> "Authorized leave"
    "C" -> "Cancelled"
    "Q" -> "Pending"
    else -> "Status unavailable"
}

@Composable
internal fun OfficialAttendanceDots(recentHistory: List<AttendanceRecord>) {
    val recent = recentHistory.take(ATTENDANCE_HISTORY_SLOTS)
    val placeholderColor = if (MaterialTheme.colorScheme.background == Palette.Ink)
        Color(0xFF3B3B3B) else Color(0xFFB8B8B8)
    val description = if (recent.isEmpty()) "No dated CUIMS attendance available"
    else buildString {
        append("Recent CUIMS attendance, newest first. ")
        append(recent.joinToString("; ") { record ->
            val date = officialRecordDate(record.date)?.format(attendanceHistoryDate) ?: record.date
            "$date: ${officialAttendanceStatusLabel(record.status)}"
        })
        val missing = ATTENDANCE_HISTORY_SLOTS - recent.size
        if (missing == 1) append(". One slot has no record")
        else if (missing > 1) append(". $missing slots have no records")
    }
    Column(Modifier.semantics { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(ATTENDANCE_HISTORY_SLOTS) { index ->
            val color = when (recent.getOrNull(index)?.status) {
                "P" -> Palette.Green
                "A" -> Palette.Red
                "L" -> Color(0xFF4F8DD8)
                "C", "Q" -> Palette.Amber
                else -> placeholderColor
            }
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(color))
        }
    }
}

/** Staggered fade+rise entrance. */
@Composable
fun Enter(index: Int, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(40L * index); shown = true }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(420), label = "fade")
    val offset by animateFloatAsState(if (shown) 0f else 18f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow), label = "rise")
    Box(Modifier.offset(y = offset.dp).graphicsLayer { this.alpha = alpha }) { content() }
}

@Composable
fun SectionTitle(title: String, trailing: String? = null, onTrailing: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onTrailing?.invoke() }.padding(6.dp))
    }
}

@Composable
fun EmptyState(title: String, body: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // Original line-art: open book + rising sun arc
        Canvas(Modifier.size(120.dp)) {
            val ink = Palette.BrandRedBright; val amber = Palette.Amber
            drawArc(amber, 180f, 180f, false, Offset(size.width * 0.3f, size.height * 0.18f),
                Size(size.width * 0.4f, size.width * 0.4f), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            drawLine(ink, Offset(size.width * 0.5f, size.height * 0.45f), Offset(size.width * 0.5f, size.height * 0.82f), 3.dp.toPx(), StrokeCap.Round)
            drawLine(ink, Offset(size.width * 0.5f, size.height * 0.45f), Offset(size.width * 0.16f, size.height * 0.36f), 3.dp.toPx(), StrokeCap.Round)
            drawLine(ink, Offset(size.width * 0.16f, size.height * 0.36f), Offset(size.width * 0.16f, size.height * 0.74f), 3.dp.toPx(), StrokeCap.Round)
            drawLine(ink, Offset(size.width * 0.16f, size.height * 0.74f), Offset(size.width * 0.5f, size.height * 0.82f), 3.dp.toPx(), StrokeCap.Round)
            drawLine(ink, Offset(size.width * 0.5f, size.height * 0.45f), Offset(size.width * 0.84f, size.height * 0.36f), 3.dp.toPx(), StrokeCap.Round)
            drawLine(ink, Offset(size.width * 0.84f, size.height * 0.36f), Offset(size.width * 0.84f, size.height * 0.74f), 3.dp.toPx(), StrokeCap.Round)
            drawLine(ink, Offset(size.width * 0.84f, size.height * 0.74f), Offset(size.width * 0.5f, size.height * 0.82f), 3.dp.toPx(), StrokeCap.Round)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            Button(onClick = onAction, shape = RoundedCornerShape(12.dp)) { Text(action) }
        }
    }
}

internal fun tableImportLabel(log: SyncLog?, now: Long = System.currentTimeMillis()): String {
    if (log == null) return "no app-wide table import yet"
    val label = when (log.source) {
        ImportSource.CUIMS_AUTO.tag, ImportSource.CUIMS_REVIEWED.tag -> "CUIMS table import"
        BACKUP_IMPORT_SOURCE -> "local backup import"
        ImportSource.PASTED_TEXT.tag -> "pasted data import"
        else -> "table import"
    }
    return "app-wide $label · ${relativeTime(log.at, now)}"
}

fun relativeTime(at: Long, now: Long = System.currentTimeMillis()): String {
    if (at <= 0L || at > now) return "time unavailable"
    val min = (now - at) / 60000
    return when {
        min < 1 -> "just now"; min < 60 -> "${min}m ago"
        min < 1440 -> "${min / 60}h ago"; else -> "${min / 1440}d ago"
    }
}
