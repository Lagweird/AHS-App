package org.americanheritageschool.app.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ContactPage
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.launch
import org.americanheritageschool.app.core.MentorDirectoryEntry
import org.americanheritageschool.app.core.db
import org.americanheritageschool.app.ui.Ahs
import org.americanheritageschool.app.ui.AhsTopBar
import org.americanheritageschool.app.ui.CenteredProgress
import org.americanheritageschool.app.ui.EmptyState
import org.americanheritageschool.app.ui.ErrorText
import org.americanheritageschool.app.ui.LabelHeader
import org.americanheritageschool.app.ui.Pill
import org.americanheritageschool.app.ui.Tone
import org.americanheritageschool.app.ui.friendlyMessage
import org.americanheritageschool.app.ui.openExternal

private val supportTitle = Regex("principal|specialist|director|coordinator|advisor", RegexOption.IGNORE_CASE)

/**
 * src/app/app/mentor/directory/page.tsx — Internal Directory.
 * Reads the `mentor_directory` view so admin-only notes never leave the server.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MentorDirectoryScreen(onBack: () -> Unit) {
    val c = Ahs.colors
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<MentorDirectoryEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }

    suspend fun load() {
        try {
            rows = db.from("mentor_directory").select { order("full_name", Order.ASCENDING) }.decodeList()
            error = null
        } catch (e: Exception) {
            error = e.friendlyMessage()
        }
        loading = false
    }
    LaunchedEffect(Unit) { load() }

    val q = query.trim().lowercase()
    val filtered = if (q.isEmpty()) rows else rows.filter {
        it.fullName.lowercase().contains(q) || it.staffTitle.orEmpty().lowercase().contains(q) ||
            it.contactThemFor.orEmpty().lowercase().contains(q)
    }
    // People you route questions to first, then mentors.
    val support = filtered.filter { !it.isMentor || it.contactThemFor != null || supportTitle.containsMatchIn(it.staffTitle.orEmpty()) }
        .sortedBy { it.fullName }
    val supportIds = support.map { it.id }.toSet()
    val mentors = filtered.filter { it.id !in supportIds }.sortedBy { it.fullName }
    val groups = listOf("Leadership & support staff" to support, "Mentors" to mentors).filter { it.second.isNotEmpty() }

    Scaffold(topBar = { AhsTopBar("Internal Directory", onBack = onBack) }, containerColor = c.surfaceBase) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; load(); refreshing = false } },
            modifier = Modifier.padding(pad).fillMaxSize(),
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                item {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        placeholder = { Text("Search name, title, or topic…") },
                        leadingIcon = { Icon(Icons.Outlined.Search, null) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                item {
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Lock, null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
                        Text(
                            "Staff and mentors only — not shared with families.",
                            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
                error?.let { item { ErrorText("Could not load the directory: $it", Modifier.padding(16.dp)) } }
                when {
                    loading -> item { CenteredProgress(Modifier.padding(top = 40.dp)) }
                    q.isNotEmpty() && filtered.isEmpty() ->
                        item { EmptyState(Icons.Outlined.SearchOff, "No results for “$query”", modifier = Modifier.padding(16.dp)) }
                    rows.isEmpty() && error == null ->
                        item { EmptyState(Icons.Outlined.ContactPage, "The directory is empty.", modifier = Modifier.padding(16.dp)) }
                }
                groups.forEach { (title, list) ->
                    item(key = "h-$title") { LabelHeader("$title · ${list.size}", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)) }
                    items(list, key = { it.id }) { r ->
                        DirectoryRow(r)
                        HorizontalDivider(color = c.borderSubtle, modifier = Modifier.padding(start = 16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectoryRow(r: MentorDirectoryEntry) {
    val c = Ahs.colors
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(r.fullName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = c.textPrimary)
                r.staffTitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.textSecondary) }
            }
            if (r.isMentor) Pill("Mentor", Tone.Heritage)
        }
        r.contactThemFor?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            r.email?.let { e -> ContactButton(Icons.Outlined.Email, "Email") { context.openExternal("mailto:$e") } }
            r.phone?.let { p -> ContactButton(Icons.Outlined.Phone, "Call") { context.openExternal("tel:${p.filter { it.isDigit() || it == '+' }}") } }
            r.bookingLink?.let { l -> ContactButton(Icons.Outlined.CalendarMonth, "Book") { context.openExternal(l) } }
        }
        r.weeklyAvailability?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.textSecondary) }
    }
}

@Composable
private fun ContactButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 8.dp)) {
        Icon(icon, null, modifier = Modifier.size(16.dp))
        Text(label, modifier = Modifier.padding(start = 4.dp))
    }
}
