package org.americanheritageschool.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/** The web's card surface: elevated, subtle border, soft shadow. */
@Composable
fun Modifier.card(padding: Dp = 16.dp): Modifier {
    val c = Ahs.colors
    val shape = RoundedCornerShape(12.dp)
    return this
        .fillMaxWidth()
        .shadow(1.dp, shape, ambientColor = Color.Black.copy(alpha = 0.04f), spotColor = Color.Black.copy(alpha = 0.04f))
        .background(c.surfaceElevated, shape)
        .border(1.dp, c.borderSubtle, shape)
        .clip(shape)
        .padding(padding)
}

/** Top bar shared by every screen; shows a back arrow when [onBack] is set. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AhsTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold) },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            }
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Ahs.colors.surfaceBase),
    )
}

@Composable
fun CenteredProgress(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

/** components/education/empty-state.tsx */
@Composable
fun EmptyState(icon: ImageVector, title: String, message: String? = null, modifier: Modifier = Modifier) {
    val c = Ahs.colors
    Column(
        modifier.card().padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(48.dp).background(c.surfaceSubtle, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = c.textMuted)
        }
        Text(title, style = MaterialTheme.typography.titleMedium, color = c.textPrimary, textAlign = TextAlign.Center)
        if (message != null) {
            Text(message, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, textAlign = TextAlign.Center)
        }
    }
}

/** components/education/progress-tracker.tsx */
@Composable
fun ProgressTrack(value: Double, label: String? = null) {
    val c = Ahs.colors
    val fraction = (value.coerceIn(0.0, 100.0) / 100).toFloat()
    Column(
        Modifier.semantics { contentDescription = "${value.roundToInt()} percent" },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.surfaceSubtle)) {
            Box(Modifier.fillMaxWidth(fraction).height(6.dp).clip(CircleShape).background(c.heritage))
        }
        if (label != null) Text(label, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
    }
}

enum class Tone { Neutral, Heritage, Danger, Success, Info, Gold }

/** Small pill badge (shadcn Badge variants used across the portal). */
@Composable
fun Pill(text: String, tone: Tone = Tone.Neutral, icon: ImageVector? = null) {
    val c = Ahs.colors
    val fg = when (tone) {
        Tone.Neutral -> c.textSecondary
        Tone.Heritage -> c.brandBlue
        Tone.Danger -> c.brandRed
        Tone.Success -> c.stateSuccess
        Tone.Info -> c.stateInfo
        Tone.Gold -> c.brandGold
    }
    val bg = if (tone == Tone.Neutral) c.surfaceSubtle else fg.copy(alpha = 0.12f)
    Row(
        Modifier.background(bg, CircleShape).padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(12.dp))
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

/** Section header styled like the web's `text-label uppercase`. */
@Composable
fun LabelHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier = modifier,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        color = Ahs.colors.textSecondary,
    )
}

@Composable
fun ErrorText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, color = Ahs.colors.brandRed, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun VSpace(h: Dp) = Spacer(Modifier.height(h))

/** Shared "relative time" from components/notification-bell.tsx. */
object RelativeTime {
    fun of(date: Instant): String {
        val mins = ((Instant.now().toEpochMilli() - date.toEpochMilli()) / 60_000.0).roundToInt()
        if (mins < 1) return "just now"
        if (mins < 60) return "${mins}m ago"
        val hours = (mins / 60.0).roundToInt()
        if (hours < 24) return "${hours}h ago"
        val days = (hours / 24.0).roundToInt()
        if (days < 7) return "${days}d ago"
        return shortDate(date)
    }
}

fun shortDate(date: Instant): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(date)

/** Opens a link in the user's browser (or mail / phone app). */
fun Context.openExternal(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // Nothing can handle it (e.g. no mail app); ignore like a dead link.
    }
}
