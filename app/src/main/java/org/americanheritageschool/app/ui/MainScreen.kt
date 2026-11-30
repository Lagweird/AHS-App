package org.americanheritageschool.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Apartment
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import coil3.compose.SubcomposeAsyncImage
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.americanheritageschool.app.R
import org.americanheritageschool.app.core.AppSession
import org.americanheritageschool.app.core.Campuses
import org.americanheritageschool.app.core.Config
import org.americanheritageschool.app.core.Destination
import org.americanheritageschool.app.core.NavItem
import org.americanheritageschool.app.core.NavSection
import org.americanheritageschool.app.core.Roles
import org.americanheritageschool.app.tools.InboxScreen
import org.americanheritageschool.app.tools.MentorDirectoryScreen
import org.americanheritageschool.app.tools.ParentProgressScreen
import org.americanheritageschool.app.tools.StudentAssignmentsScreen
import org.americanheritageschool.app.tools.StudentClassesScreen
import org.americanheritageschool.app.web.WebToolScreen

@Composable
fun RootScreen() {
    val session = LocalSession.current
    when (session.phase) {
        AppSession.Phase.Loading -> Box(
            Modifier.fillMaxSize().background(Ahs.colors.surfaceBase),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Image(painterResource(R.drawable.patriot), contentDescription = null, modifier = Modifier.size(72.dp))
                androidx.compose.material3.CircularProgressIndicator()
            }
        }
        AppSession.Phase.SignedOut -> LoginScreen()
        AppSession.Phase.SignedIn -> MainScreen()
    }
}

@Serializable object HomeRoute
@Serializable object MenuRoute
@Serializable object InboxRoute
@Serializable object AccountRoute

private data class Tab(val route: Any, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(HomeRoute, "Home", Icons.Outlined.GridView),
    Tab(MenuRoute, "Menu", Icons.AutoMirrored.Outlined.List),
    Tab(InboxRoute, "Inbox", Icons.Outlined.Inbox),
    Tab(AccountRoute, "Account", Icons.Outlined.AccountCircle),
)

/**
 * The signed-in shell. The web's sidebar + topbar become four tabs:
 * Home ("Your Tools"), Menu (the sidebar's sections), Inbox (the bell) and
 * Account (campus selector, theme, sign out). Tools open full-screen on top.
 */
@Composable
fun MainScreen() {
    val session = LocalSession.current
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination
    val onTab = tabs.any { t -> current?.hasRoute(t.route::class) == true }
    val open: (Destination) -> Unit = { nav.navigate(it) }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        containerColor = Ahs.colors.surfaceBase,
        bottomBar = {
            if (onTab) {
                NavigationBar(containerColor = Ahs.colors.surfaceElevated) {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = current?.hasRoute(tab.route::class) == true,
                            onClick = {
                                nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                if (tab.route == InboxRoute && session.unreadCount > 0) {
                                    BadgedBox(badge = { Badge { Text("${session.unreadCount}") } }) { Icon(tab.icon, null) }
                                } else {
                                    Icon(tab.icon, null)
                                }
                            },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { inner ->
        NavHost(
            nav, startDestination = HomeRoute,
            modifier = Modifier.padding(inner).consumeWindowInsets(inner),
        ) {
            composable<HomeRoute> { HomeScreen(open) }
            composable<MenuRoute> { MenuScreen(open) }
            composable<InboxRoute> { InboxScreen(open = open, onBack = null) }
            composable<AccountRoute> { AccountScreen(open) }
            composable<Destination> { DestinationScreen(it.toRoute(), nav, open) }
        }
    }
}

@Composable
private fun DestinationScreen(d: Destination, nav: NavController, open: (Destination) -> Unit) {
    val back: () -> Unit = { nav.popBackStack() }
    when (d.native) {
        Destination.Native.ParentProgress -> ParentProgressScreen(back)
        Destination.Native.Inbox -> InboxScreen(open = open, onBack = back)
        Destination.Native.StudentAssignments -> StudentAssignmentsScreen(back)
        Destination.Native.StudentClasses -> StudentClassesScreen(back)
        Destination.Native.MentorDirectory -> MentorDirectoryScreen(back)
        null -> WebToolScreen(d.url, d.title, back)
    }
}

// MARK: - Home (src/app/app/page.tsx — "Your Tools")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(open: (Destination) -> Unit) {
    val session = LocalSession.current
    val c = Ahs.colors
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }

    Scaffold(
        topBar = { AhsTopBar("Your Tools", actions = { if (session.showsCampusPicker) CampusMenu() }) },
        containerColor = c.surfaceBase,
    ) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; session.loadNav(); refreshing = false } },
            modifier = Modifier.padding(pad).fillMaxSize(),
        ) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(160.dp),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        session.profile?.fullName?.split(" ")?.firstOrNull()?.let {
                            Text("Welcome, $it", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                        }
                        Text("Select a tool to get started.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                    }
                }
                val items = session.allItems
                when {
                    session.navLoading && items.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                        CenteredProgress(Modifier.padding(top = 40.dp).heightIn(max = 80.dp))
                    }
                    items.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            "No tools are enabled for your account yet. Contact an administrator if you believe this is an error.",
                            style = MaterialTheme.typography.bodyMedium, color = c.textMuted,
                        )
                    }
                    else -> items(items, key = { it.id }) { item -> ToolCard(item) { open(Destination.of(item)) } }
                }
            }
        }
    }
}

@Composable
private fun ToolCard(item: NavItem, onClick: () -> Unit) {
    val c = Ahs.colors
    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .card(14.dp)
            .heightIn(min = 102.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(40.dp).background(c.accent.copy(alpha = 0.1f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) { Icon(ToolIcon.of(item.tool.icon), contentDescription = null, tint = c.accent, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.weight(1f, fill = false))
        Column {
            Text(
                item.tool.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(item.tool.section, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
    }
}

// MARK: - Menu (src/components/sidebar.tsx — tools grouped by section, searchable)

@Composable
private fun MenuScreen(open: (Destination) -> Unit) {
    val session = LocalSession.current
    val c = Ahs.colors
    var query by rememberSaveable { mutableStateOf("") }
    val q = query.trim().lowercase()
    val filtered: List<NavSection> = if (q.isEmpty()) session.sections else session.sections.mapNotNull { s ->
        val items = s.items.filter { it.tool.label.lowercase().contains(q) || s.section.lowercase().contains(q) }
        if (items.isEmpty()) null else NavSection(s.section, items)
    }

    Scaffold(
        topBar = { AhsTopBar("Menu", actions = { if (session.showsCampusPicker) CampusMenu() }) },
        containerColor = c.surfaceBase,
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text("Find a tool") },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (q.isNotEmpty() && filtered.isEmpty()) {
                item { EmptyState(Icons.Outlined.SearchOff, "No results for “$query”", modifier = Modifier.padding(16.dp)) }
            }
            filtered.forEach { section ->
                item(key = "h-${section.section}") { LabelHeader(section.section, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)) }
                items(section.items, key = { it.id }) { item ->
                    val d = Destination.of(item)
                    ListItem(
                        headlineContent = { Text(item.tool.label) },
                        leadingContent = { Icon(ToolIcon.of(item.tool.icon), null, tint = c.accent) },
                        trailingContent = if (d.native == null) {
                            { Icon(Icons.Outlined.Language, contentDescription = "Opens the web page", tint = c.textMuted, modifier = Modifier.size(16.dp)) }
                        } else null,
                        colors = ListItemDefaults.colors(containerColor = c.surfaceBase),
                        modifier = Modifier.clickable { open(d) },
                    )
                }
            }
        }
    }
}

/** The topbar campus selector. */
@Composable
fun CampusMenu() {
    val session = LocalSession.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) {
            Icon(Icons.Outlined.Apartment, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                Campuses.short[session.selectedCampus] ?: "All",
                modifier = Modifier.padding(start = 6.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Campuses.options.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    trailingIcon = { if (value == session.selectedCampus) Icon(Icons.Outlined.Check, null) },
                    onClick = { expanded = false; session.selectCampus(value) },
                )
            }
        }
    }
}

// MARK: - Account (topbar account menu: who you are, campus, theme, sign out)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountScreen(open: (Destination) -> Unit) {
    val session = LocalSession.current
    val c = Ahs.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmSignOut by remember { mutableStateOf(false) }
    val profile = session.profile
    val initials = (profile?.fullName ?: profile?.email ?: "?").split(" ").take(2)
        .mapNotNull { it.firstOrNull()?.uppercase() }.joinToString("")

    Scaffold(topBar = { AhsTopBar("Account") }, containerColor = c.surfaceBase) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        val placeholder = @Composable {
                            Box(Modifier.size(52.dp).background(c.brandBlue, CircleShape), contentAlignment = Alignment.Center) {
                                Text(initials, color = Color.White, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                        val avatar = profile?.avatarUrl
                        if (avatar.isNullOrBlank()) placeholder() else SubcomposeAsyncImage(
                            model = avatar, contentDescription = null, contentScale = ContentScale.Crop,
                            loading = { placeholder() }, error = { placeholder() },
                            modifier = Modifier.size(52.dp).clip(CircleShape),
                        )
                        Column {
                            Text(profile?.fullName ?: "Signed in", style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                            profile?.email?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary) }
                        }
                    }
                    if (session.roles.isNotEmpty()) {
                        HorizontalDivider(color = c.borderSubtle)
                        Row {
                            Text("Roles", color = c.textPrimary, modifier = Modifier.padding(end = 16.dp))
                            Text(session.roles.joinToString(", ") { Roles.label(it) }, color = c.textSecondary)
                        }
                    }
                }
            }

            if (session.showsCampusPicker) {
                item {
                    Column(Modifier.card(0.dp)) {
                        LabelHeader("Campus", Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
                        Campuses.options.forEach { (value, label) ->
                            Row(
                                Modifier.fillMaxWidth().clickable { session.selectCampus(value) }.padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = session.selectedCampus == value, onClick = { session.selectCampus(value) })
                                Text(label, color = c.textPrimary)
                            }
                        }
                    }
                }
            } else session.pinnedCampus?.let { pinned ->
                item {
                    Row(Modifier.card()) {
                        Text("Campus", color = c.textPrimary, modifier = Modifier.weight(1f))
                        Text(Campuses.label(pinned), color = c.textSecondary)
                    }
                }
            }

            item {
                Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabelHeader("Appearance")
                    val options = listOf("system" to "System", "light" to "Light", "dark" to "Dark")
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        options.forEachIndexed { i, (value, label) ->
                            SegmentedButton(
                                selected = session.theme == value,
                                onClick = { session.selectTheme(value) },
                                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                            ) { Text(label) }
                        }
                    }
                }
            }

            item {
                Column(Modifier.card(0.dp)) {
                    AccountLink(Icons.AutoMirrored.Outlined.HelpOutline, "Help & how-tos") { open(Destination("/app/help", "Help")) }
                    HorizontalDivider(color = c.borderSubtle)
                    AccountLink(Icons.AutoMirrored.Outlined.OpenInNew, "Open the portal in your browser") { context.openExternal("${Config.WEB_ORIGIN}/app") }
                    HorizontalDivider(color = c.borderSubtle)
                    AccountLink(Icons.Outlined.PrivacyTip, "Privacy Policy") { context.openExternal(Config.PRIVACY_POLICY) }
                }
            }

            item {
                TextButton(onClick = { confirmSignOut = true }, modifier = Modifier.fillMaxWidth().card(0.dp)) {
                    Text("Sign out", color = c.brandRed, modifier = Modifier.padding(vertical = 4.dp))
                }
            }
        }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out of American Heritage?") },
            confirmButton = {
                TextButton(onClick = { confirmSignOut = false; scope.launch { session.signOut() } }) {
                    Text("Sign out", color = c.brandRed)
                }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AccountLink(icon: ImageVector, label: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        leadingContent = { Icon(icon, null, tint = Ahs.colors.accent) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}
