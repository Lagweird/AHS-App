package org.americanheritageschool.app.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Drafts
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.launch
import org.americanheritageschool.app.core.AppNotification
import org.americanheritageschool.app.core.Destination
import org.americanheritageschool.app.core.Iso
import org.americanheritageschool.app.core.NotificationSources
import org.americanheritageschool.app.core.db
import org.americanheritageschool.app.ui.Ahs
import org.americanheritageschool.app.ui.AhsTopBar
import org.americanheritageschool.app.ui.CenteredProgress
import org.americanheritageschool.app.ui.EmptyState
import org.americanheritageschool.app.ui.ErrorText
import org.americanheritageschool.app.ui.LabelHeader
import org.americanheritageschool.app.ui.LocalSession
import org.americanheritageschool.app.ui.Pill
import org.americanheritageschool.app.ui.RelativeTime
import org.americanheritageschool.app.ui.friendlyMessage
import org.americanheritageschool.app.ui.openExternal
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * src/app/app/parent/inbox/page.tsx, also used as the app-wide bell.
 * Rows are app_notifications scoped by RLS to the caller; marking read is
 * the UPDATE the "update own" policy allows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(open: (Destination) -> Unit, onBack: (() -> Unit)?) {
    val session = LocalSession.current
    val c = Ahs.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<AppNotification>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        error = null
        try {
            rows = db.from("app_notifications").select {
                order("created_at", Order.DESCENDING)
                limit(200)
            }.decodeList()
        } catch (e: Exception) {
            error = e.friendlyMessage()
        }
        loading = false
        session.refreshUnread()
    }

    suspend fun markRead(ids: List<String>) {
        if (ids.isEmpty()) return
        val now = Iso.now()
        rows = rows.map { if (it.id in ids && it.readAt == null) it.copy(readAt = now) else it }
        try {
            db.from("app_notifications").update({ set("read_at", now) }) {
                filter {
                    isIn("id", ids)
                    exact("read_at", null)
                }
            }
        } catch (e: Exception) {
            error = e.friendlyMessage()
        }
        session.refreshUnread()
    }

    LaunchedEffect(Unit) { load() }

    val unread = rows.filter { it.isUnread }
    val groups = rows.groupBy { dayLabel(it) }

    Scaffold(
        topBar = {
            AhsTopBar("Inbox", onBack = onBack, actions = {
                if (unread.isNotEmpty()) {
                    IconButton(onClick = { scope.launch { markRead(unread.map { it.id }) } }) {
                        Icon(Icons.Outlined.DoneAll, contentDescription = "Mark all read")
                    }
                }
            })
        },
        containerColor = c.surfaceBase,
    ) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; load(); refreshing = false } },
            modifier = Modifier.padding(pad).fillMaxSize(),
        ) {
            when {
                loading && rows.isEmpty() -> CenteredProgress()
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                    error?.let { item { ErrorText("Couldn't load your inbox: $it", Modifier.padding(16.dp)) } }
                    if (!loading && error == null && rows.isEmpty()) {
                        item {
                            EmptyState(
                                Icons.Outlined.Drafts, "Nothing here yet",
                                "When the school confirms a request, places a course, or sends you a notice, it will show up here.",
                                Modifier.padding(16.dp),
                            )
                        }
                    }
                    groups.forEach { (day, items) ->
                        item(key = "d-$day") { LabelHeader(day, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)) }
                        items(items, key = { it.id }) { n ->
                            NotificationRow(n) {
                                if (n.isUnread) scope.launch { markRead(listOf(n.id)) }
                                val url = n.url
                                if (!url.isNullOrEmpty()) {
                                    val d = Destination.of(url, n.title)
                                    if (d.isExternal) context.openExternal(d.url) else open(d)
                                }
                            }
                            HorizontalDivider(color = c.borderSubtle, modifier = Modifier.padding(start = 34.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationRow(n: AppNotification, onClick: () -> Unit) {
    val c = Ahs.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.padding(top = 6.dp).size(8.dp)
                .background(if (n.isUnread) c.brandGold else Color.Transparent, CircleShape),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill(NotificationSources.label(n.source))
                Text(RelativeTime.of(n.created), style = MaterialTheme.typography.bodySmall, color = c.textMuted)
            }
            Text(
                n.title, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary,
                fontWeight = if (n.isUnread) FontWeight.SemiBold else FontWeight.Medium,
            )
            if (!n.body.isNullOrEmpty()) {
                Text(n.body, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            if (n.emailStatus == "sent") Text("Emailed", style = MaterialTheme.typography.labelSmall, color = c.textMuted)
        }
        if (n.url != null) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = c.textMuted)
    }
}

private fun dayLabel(n: AppNotification): String {
    val zone = ZoneId.systemDefault()
    val d = n.created.atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return when {
        d == today -> "Today"
        d == today.minusDays(1) -> "Yesterday"
        d.year == today.year -> d.format(DateTimeFormatter.ofPattern("EEEE, MMMM d"))
        else -> d.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy"))
    }
}
