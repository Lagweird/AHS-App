package org.americanheritageschool.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.automirrored.outlined.ContactSupport
import androidx.compose.material.icons.automirrored.outlined.EventNote
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.AssignmentTurnedIn
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.Construction
import androidx.compose.material.icons.outlined.ContactPage
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Functions
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.GppMaybe
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VolunteerActivism
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.outlined.Work
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import org.americanheritageschool.app.core.AppSession

val LocalSession = staticCompositionLocalOf<AppSession> { error("No AppSession provided") }

/** Heritage design tokens from src/app/globals.css (:root light, .dark dark). */
@Immutable
data class AhsColors(
    val brandBlue: Color,
    val brandGold: Color,
    val brandRed: Color,
    val surfaceBase: Color,
    val surfaceSubtle: Color,
    val surfaceElevated: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val borderSubtle: Color,
    val stateSuccess: Color,
    val stateInfo: Color,
    /** Interactive accent: Heritage blue in light, gold in dark (as the web does). */
    val accent: Color,
    /** --gradient-heritage */
    val heritage: Brush,
)

private val Light = AhsColors(
    brandBlue = Color(0xFF1B2A57), brandGold = Color(0xFFD4AF37), brandRed = Color(0xFFC1272D),
    surfaceBase = Color(0xFFF8FAFC), surfaceSubtle = Color(0xFFF1F5F9), surfaceElevated = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF0B1220), textSecondary = Color(0xFF475569), textMuted = Color(0xFF94A3B8),
    borderSubtle = Color(0xFFE2E8F0), stateSuccess = Color(0xFF16A34A), stateInfo = Color(0xFF2563EB),
    accent = Color(0xFF1B2A57),
    heritage = Brush.linearGradient(0f to Color(0xFF1B2A57), 0.7f to Color(0xFF243B7A), 1f to Color(0xFFD4AF37)),
)

private val Dark = AhsColors(
    brandBlue = Color(0xFF6A83D9), brandGold = Color(0xFFE0BF4F), brandRed = Color(0xFFE4515A),
    surfaceBase = Color(0xFF0B1220), surfaceSubtle = Color(0xFF111A2E), surfaceElevated = Color(0xFF141F3A),
    textPrimary = Color(0xFFF1F5F9), textSecondary = Color(0xFFA8B4CF), textMuted = Color(0xFF6B7894),
    borderSubtle = Color(0xFF1F2B47), stateSuccess = Color(0xFF2ECC6A), stateInfo = Color(0xFF60A0F6),
    accent = Color(0xFFE0BF4F),
    heritage = Brush.linearGradient(0f to Color(0xFF223468), 0.7f to Color(0xFF2E4A99), 1f to Color(0xFFD4AF37)),
)

val LocalAhsColors = staticCompositionLocalOf { Light }

object Ahs {
    val colors: AhsColors @Composable get() = LocalAhsColors.current
}

@Composable
fun AhsTheme(theme: String, content: @Composable () -> Unit) {
    val dark = when (theme) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val c = if (dark) Dark else Light
    val scheme = if (dark) darkColorScheme(
        primary = c.accent, onPrimary = Color(0xFF0B1220),
        secondary = c.brandBlue, tertiary = c.brandGold, error = c.brandRed,
        background = c.surfaceBase, onBackground = c.textPrimary,
        surface = c.surfaceBase, onSurface = c.textPrimary,
        surfaceVariant = c.surfaceSubtle, onSurfaceVariant = c.textSecondary,
        surfaceContainer = c.surfaceElevated, surfaceContainerHigh = c.surfaceElevated,
        surfaceContainerLow = c.surfaceSubtle, outline = c.textMuted, outlineVariant = c.borderSubtle,
        secondaryContainer = c.surfaceSubtle, onSecondaryContainer = c.accent,
    ) else lightColorScheme(
        primary = c.accent, onPrimary = Color.White,
        secondary = c.brandBlue, tertiary = c.brandGold, error = c.brandRed,
        background = c.surfaceBase, onBackground = c.textPrimary,
        surface = c.surfaceBase, onSurface = c.textPrimary,
        surfaceVariant = c.surfaceSubtle, onSurfaceVariant = c.textSecondary,
        surfaceContainer = c.surfaceElevated, surfaceContainerHigh = c.surfaceElevated,
        surfaceContainerLow = c.surfaceSubtle, outline = c.textMuted, outlineVariant = c.borderSubtle,
        secondaryContainer = Color(0xFFE3E8F4), onSecondaryContainer = c.accent,
    )
    CompositionLocalProvider(LocalAhsColors provides c) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/**
 * Lucide icon names stored in `tools.icon` → Material icons.
 * Mirrors ICON_MAP in src/components/sidebar.tsx; unknown names fall back to a grid.
 */
object ToolIcon {
    private val map: Map<String, ImageVector> = mapOf(
        "ListChecks" to Icons.Outlined.Checklist,
        "TrendingUp" to Icons.AutoMirrored.Outlined.TrendingUp,
        "Ticket" to Icons.Outlined.ConfirmationNumber,
        "ClipboardList" to Icons.AutoMirrored.Outlined.Assignment,
        "Users" to Icons.Outlined.Group,
        "Settings" to Icons.Outlined.Settings,
        "Activity" to Icons.Outlined.MonitorHeart,
        "School" to Icons.Outlined.School,
        "Filter" to Icons.Outlined.FilterList,
        "Target" to Icons.Outlined.TrackChanges,
        "Anvil" to Icons.Outlined.Construction,
        "ClipboardCheck" to Icons.Outlined.AssignmentTurnedIn,
        "CalendarCheck" to Icons.Outlined.EventAvailable,
        "Inbox" to Icons.Outlined.Inbox,
        "BarChart3" to Icons.Outlined.BarChart,
        "BookOpen" to Icons.AutoMirrored.Outlined.MenuBook,
        "GraduationCap" to Icons.Outlined.School,
        "CheckSquare" to Icons.Outlined.CheckBox,
        "Gauge" to Icons.Outlined.Speed,
        "Sparkles" to Icons.Outlined.AutoAwesome,
        "Radar" to Icons.Outlined.Radar,
        "ListTodo" to Icons.AutoMirrored.Outlined.FormatListBulleted,
        "NotebookPen" to Icons.Outlined.EditNote,
        "LayoutGrid" to Icons.Outlined.GridView,
        "LibraryBig" to Icons.Outlined.LocalLibrary,
        "Route" to Icons.Outlined.Route,
        "ScrollText" to Icons.Outlined.Description,
        "ShieldAlert" to Icons.Outlined.GppMaybe,
        "Gavel" to Icons.Outlined.Gavel,
        "HeartHandshake" to Icons.Outlined.VolunteerActivism,
        "ChartNoAxesCombined" to Icons.Outlined.Insights,
        "MessagesSquare" to Icons.Outlined.Forum,
        "Eye" to Icons.Outlined.Visibility,
        "Clapperboard" to Icons.Outlined.Movie,
        "Clock" to Icons.Outlined.Schedule,
        "Contact" to Icons.Outlined.ContactPage,
        "PenTool" to Icons.Outlined.Draw,
        "Sigma" to Icons.Outlined.Functions,
        "UsersRound" to Icons.Outlined.Groups,
        "CalendarDays" to Icons.Outlined.CalendarMonth,
        "Briefcase" to Icons.Outlined.Work,
        "Bug" to Icons.Outlined.BugReport,
        "MapPin" to Icons.Outlined.Place,
        "Home" to Icons.Outlined.Home,
        "Blocks" to Icons.Outlined.Widgets,
        "MessageCircleQuestion" to Icons.AutoMirrored.Outlined.ContactSupport,
        "Search" to Icons.Outlined.Search,
        "CalendarClock" to Icons.AutoMirrored.Outlined.EventNote,
    )

    fun of(lucide: String?): ImageVector = map[lucide.orEmpty()] ?: Icons.Outlined.GridView
}
