package org.americanheritageschool.app.tools

import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Count
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.americanheritageschool.app.core.Iso
import org.americanheritageschool.app.core.LmsEnrollment
import org.americanheritageschool.app.core.Student
import org.americanheritageschool.app.core.concurrentMap
import org.americanheritageschool.app.core.db
import org.americanheritageschool.app.ui.Ahs
import org.americanheritageschool.app.ui.AhsTopBar
import org.americanheritageschool.app.ui.CenteredProgress
import org.americanheritageschool.app.ui.EmptyState
import org.americanheritageschool.app.ui.LocalSession
import org.americanheritageschool.app.ui.Pill
import org.americanheritageschool.app.ui.ProgressTrack
import org.americanheritageschool.app.ui.Tone
import org.americanheritageschool.app.ui.card
import org.americanheritageschool.app.ui.friendlyMessage
import org.americanheritageschool.app.ui.shortDate
import java.time.Instant
import kotlin.math.roundToInt

private data class CourseSummary(
    val enrollment: LmsEnrollment,
    val totalItems: Int,
    val completedItems: Int,
    val overdue: Int,
    val lastActive: Instant?,
) {
    val pct: Int get() = if (totalItems > 0) (completedItems.toDouble() / totalItems * 100).roundToInt() else 0
}

private data class ChildSummary(val student: Student, val courses: List<CourseSummary>, val tutorSessions: Int)

@Serializable private data class Guardian(@SerialName("household_id") val householdId: String)
@Serializable private data class ProgressRow(
    @SerialName("item_id") val itemId: String,
    @SerialName("completed_at") val completedAt: String? = null,
    @SerialName("last_viewed_at") val lastViewedAt: String? = null,
)
@Serializable private data class SchedRow(@SerialName("item_id") val itemId: String)

/**
 * src/app/app/parent/overview/page.tsx — "Student Progress".
 * Guardian email → households → active children → their portal courses.
 * Every child, and every course within a child, loads at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParentProgressScreen(onBack: () -> Unit) {
    val session = LocalSession.current
    val c = Ahs.colors
    val scope = rememberCoroutineScope()
    var children by remember { mutableStateOf<List<ChildSummary>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    suspend fun load() {
        val email = session.profile?.email ?: run { children = emptyList(); return }
        try {
            val guardians = db.from("household_guardians").select(Columns.list("household_id")) {
                filter { ilike("email", email) }
                limit(20)
            }.decodeList<Guardian>()
            val householdIds = guardians.map { it.householdId }.distinct()
            if (householdIds.isEmpty()) { children = emptyList(); return }
            val kids = db.from("students").select {
                filter {
                    isIn("household_id", householdIds)
                    eq("is_active", true)
                }
                limit(20)
            }.decodeList<Student>()
            children = concurrentMap(kids) { summary(it) }
            error = null
        } catch (e: Exception) {
            error = e.friendlyMessage()
        }
    }
    LaunchedEffect(Unit) { load() }

    Scaffold(topBar = { AhsTopBar("Student Progress", onBack = onBack) }, containerColor = c.surfaceBase) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; load(); refreshing = false } },
            modifier = Modifier.padding(pad).fillMaxSize(),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    Text(
                        "How your students are doing in their AHS Online courses.",
                        style = MaterialTheme.typography.bodyMedium, color = c.textSecondary,
                    )
                }
                val list = children
                when {
                    error != null -> item { EmptyState(Icons.Outlined.Warning, "Couldn't load progress", error) }
                    list == null -> item { CenteredProgress(Modifier.padding(top = 40.dp)) }
                    list.isEmpty() -> item {
                        EmptyState(
                            Icons.Outlined.Group, "No students linked",
                            "No students are linked to your account yet. If that seems wrong, contact the school office — your login email must match the guardian email on file.",
                        )
                    }
                    else -> items(list, key = { it.student.id }) { ChildCard(it) }
                }
            }
        }
    }
}

private suspend fun summary(student: Student): ChildSummary = coroutineScope {
    val tutorReq = async {
        runCatching {
            db.from("ai_tutor_sessions").select(Columns.list("id")) {
                head = true
                count(Count.EXACT)
                filter { eq("student_id", student.id) }
            }.countOrNull()?.toInt()
        }.getOrNull() ?: 0
    }
    val enrollments = db.from("lms_enrollments").select(Columns.raw(LmsEnrollment.SELECT)) {
        filter {
            eq("student_id", student.id)
            eq("status", "enrolled")
        }
    }.decodeList<LmsEnrollment>()
    val courses = concurrentMap(enrollments) { course(it) }
    ChildSummary(student, courses, tutorReq.await())
}

private suspend fun course(e: LmsEnrollment): CourseSummary = coroutineScope {
    val itemsReq = async {
        db.from("lms_items").select(Columns.list("id")) {
            head = true
            count(Count.EXACT)
            filter { eq("release_id", e.section.releaseId) }
        }.countOrNull()?.toInt() ?: 0
    }
    val progressReq = async {
        db.from("lms_progress").select(Columns.list("item_id", "completed_at", "last_viewed_at")) {
            filter { eq("enrollment_id", e.id) }
            limit(1000)
        }.decodeList<ProgressRow>()
    }
    val schedReq = async {
        db.from("lms_item_schedule").select(Columns.list("item_id")) {
            filter {
                eq("section_id", e.sectionId)
                filterNot("due_at", FilterOperator.IS, "null")
                lt("due_at", Iso.now())
            }
            limit(200)
        }.decodeList<SchedRow>()
    }
    val progress = progressReq.await()
    val done = progress.filter { it.completedAt != null }.map { it.itemId }.toSet()
    CourseSummary(
        enrollment = e,
        totalItems = itemsReq.await(),
        completedItems = done.size,
        overdue = schedReq.await().count { it.itemId !in done },
        lastActive = progress.mapNotNull { Iso.parse(it.lastViewedAt) }.maxOrNull(),
    )
}

@Composable
private fun ChildCard(child: ChildSummary) {
    val c = Ahs.colors
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text(child.student.fullName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
            val meta = buildList {
                child.student.grade?.let { add("Grade $it") }
                add("${child.courses.size} course(s)")
                if (child.tutorSessions > 0) add("${child.tutorSessions} Study Companion conversation(s)")
            }.joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
        if (child.courses.isEmpty()) {
            Text("Not enrolled in any portal courses yet.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
        child.courses.forEach { course ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .border(1.dp, c.borderSubtle, RoundedCornerShape(8.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Outlined.MenuBook, null, tint = c.textPrimary, modifier = Modifier.size(16.dp))
                    Text(
                        course.enrollment.section.course.title, style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium, color = c.textPrimary,
                        modifier = Modifier.weight(1f).padding(start = 6.dp),
                    )
                    if (course.overdue > 0) Pill("${course.overdue} overdue", Tone.Danger, Icons.Outlined.Warning)
                }
                Text(
                    course.lastActive?.let { "last active ${shortDate(it)}" } ?: "no activity yet",
                    style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                )
                ProgressTrack(course.pct.toDouble(), "${course.completedItems}/${course.totalItems} items · ${course.pct}%")
            }
        }
    }
}
