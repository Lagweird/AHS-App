package org.americanheritageschool.app.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.query.Columns
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.americanheritageschool.app.core.AppJson
import org.americanheritageschool.app.core.Iso
import org.americanheritageschool.app.core.LmsEnrollment
import org.americanheritageschool.app.core.Student
import org.americanheritageschool.app.core.concurrentMap
import org.americanheritageschool.app.core.db
import org.americanheritageschool.app.core.supabase
import org.americanheritageschool.app.ui.Ahs
import org.americanheritageschool.app.ui.AhsTopBar
import org.americanheritageschool.app.ui.CenteredProgress
import org.americanheritageschool.app.ui.EmptyState
import org.americanheritageschool.app.ui.ErrorText
import org.americanheritageschool.app.ui.LabelHeader
import org.americanheritageschool.app.ui.LocalSession
import org.americanheritageschool.app.ui.Pill
import org.americanheritageschool.app.ui.ProgressTrack
import org.americanheritageschool.app.ui.Tone
import org.americanheritageschool.app.ui.friendlyMessage
import org.americanheritageschool.app.ui.openExternal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** use-student.ts — the students row for the signed-in student. */
private suspend fun loadStudent(userId: String?): Student? {
    if (userId == null) return null
    return runCatching {
        db.from("students").select {
            filter { eq("profile_id", userId) }
            limit(1)
        }.decodeList<Student>().firstOrNull()
    }.getOrNull()
}

// MARK: - Assignments (src/app/app/student/assignments/page.tsx)

private data class WorkItem(
    val id: String,
    val title: String,
    val type: String,
    val points: Double?,
    val course: String,
    val due: Instant?,
    val status: String,
    val score: Double?,
) {
    val isOpen: Boolean get() = status in setOf("not started", "draft", "returned")

    /** toRow() in the web page. */
    val displayStatus: Pair<String, Tone>
        get() = when (status) {
            "graded" -> "Graded" to Tone.Success
            "submitted" -> "Submitted" to Tone.Info
            else -> if (due != null && due < Instant.now()) "Overdue" to Tone.Danger else "Not started" to Tone.Neutral
        }
}

@Serializable private data class ItemRow(val id: String, val title: String, val type: String, @SerialName("points_possible") val pointsPossible: Double? = null)
@Serializable private data class DueRow(@SerialName("item_id") val itemId: String, @SerialName("due_at") val dueAt: String? = null)
@Serializable private data class SubRow(@SerialName("item_id") val itemId: String, val status: String, val score: Double? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudentAssignmentsScreen(onBack: () -> Unit) {
    val session = LocalSession.current
    val c = Ahs.colors
    val scope = rememberCoroutineScope()
    var work by remember { mutableStateOf<List<WorkItem>?>(null) }
    var linked by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    suspend fun load() {
        val student = loadStudent(session.userId) ?: run { linked = false; work = emptyList(); return }
        try {
            val enrollments = db.from("lms_enrollments").select(Columns.raw(LmsEnrollment.SELECT)) {
                filter {
                    eq("student_id", student.id)
                    eq("status", "enrolled")
                }
            }.decodeList<LmsEnrollment>()
            work = concurrentMap(enrollments) { workIn(it) }.flatten()
                .sortedWith(compareBy<WorkItem> { it.due ?: Instant.MAX }.thenBy { it.course })
            error = null
        } catch (e: Exception) {
            error = e.friendlyMessage()
        }
    }
    LaunchedEffect(Unit) { load() }

    Scaffold(topBar = { AhsTopBar("Assignments", onBack = onBack) }, containerColor = c.surfaceBase) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; load(); refreshing = false } },
            modifier = Modifier.padding(pad).fillMaxSize(),
        ) {
            val list = work
            when {
                !linked -> Box(Modifier.fillMaxSize().padding(16.dp)) {
                    EmptyState(Icons.Outlined.TaskAlt, "Account not linked", "Your login isn't linked to a student record yet.")
                }
                list == null && error == null -> CenteredProgress()
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                    error?.let { item { ErrorText(it, Modifier.padding(16.dp)) } }
                    if (list != null) {
                        val open = list.filter { it.isOpen }
                        val done = list.filter { !it.isOpen }
                        item { LabelHeader("To do · ${open.size}", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)) }
                        if (open.isEmpty()) item { MutedLine("Nothing outstanding — nice work.") }
                        items(open, key = { "o-${it.id}" }) { AssignmentRow(it) }
                        item { LabelHeader("Submitted & graded · ${done.size}", Modifier.padding(start = 16.dp, top = 24.dp, bottom = 4.dp)) }
                        if (done.isEmpty()) item { MutedLine("No submissions yet.") }
                        items(done, key = { "d-${it.id}" }) { AssignmentRow(it) }
                    }
                }
            }
        }
    }
}

/** One course's assignments and quizzes, joined with due dates and submissions. */
private suspend fun workIn(e: LmsEnrollment): List<WorkItem> = coroutineScope {
    val itemsReq = async {
        db.from("lms_items").select(Columns.list("id", "title", "type", "points_possible")) {
            filter {
                eq("release_id", e.section.releaseId)
                isIn("type", listOf("assignment", "quiz"))
            }
            limit(1000)
        }.decodeList<ItemRow>()
    }
    val schedReq = async {
        db.from("lms_item_schedule").select(Columns.list("item_id", "due_at")) {
            filter { eq("section_id", e.sectionId) }
            limit(1000)
        }.decodeList<DueRow>()
    }
    val subsReq = async {
        db.from("lms_submissions").select(Columns.list("item_id", "status", "score")) {
            filter { eq("enrollment_id", e.id) }
            limit(1000)
        }.decodeList<SubRow>()
    }
    val dueBy = schedReq.await().associate { it.itemId to it.dueAt }
    val subBy = subsReq.await().associateBy { it.itemId }
    itemsReq.await().map { it ->
        val sub = subBy[it.id]
        WorkItem(
            id = it.id, title = it.title, type = it.type, points = it.pointsPossible,
            course = e.section.course.title, due = Iso.parse(dueBy[it.id]),
            status = sub?.status ?: "not started", score = sub?.score,
        )
    }
}

@Composable
private fun MutedLine(text: String) {
    Text(text, color = Ahs.colors.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

private fun Double.clean(): String = if (this % 1.0 == 0.0) toLong().toString() else toString()

private val dueFormat = DateTimeFormatter.ofPattern("MMM d, h:mm a").withZone(ZoneId.systemDefault())

@Composable
private fun AssignmentRow(item: WorkItem) {
    val c = Ahs.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = c.textPrimary, modifier = Modifier.weight(1f))
            val (label, tone) = item.displayStatus
            Pill(label, tone)
        }
        Text(
            item.course + (item.due?.let { " · Due ${dueFormat.format(it)}" } ?: ""),
            style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
        )
        when {
            item.score != null -> Text(
                "Score: ${item.score.clean()}" + (item.points?.let { " / ${it.clean()}" } ?: ""),
                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = c.textPrimary,
            )
            item.points != null -> Text("${item.points.clean()} pts", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
        }
    }
    HorizontalDivider(color = c.borderSubtle, modifier = Modifier.padding(start = 16.dp))
}

// MARK: - Classes (src/app/app/student/classes/page.tsx)

@Serializable
private data class CanvasClass(
    @SerialName("course_id") val courseIdRaw: JsonPrimitive,
    val name: String,
    val url: String,
    val pending: Boolean? = null,
    @SerialName("image_url") val imageUrl: String? = null,
    @SerialName("completion_pct") val completionPct: Double? = null,
    @SerialName("assignments_left") val assignmentsLeft: Int? = null,
) {
    /** Canvas ids may arrive as numbers or strings. */
    val courseId: String get() = courseIdRaw.content

    val footer: String
        get() {
            if (pending == true) return "This course is being updated and will be available soon."
            val pct = completionPct ?: return "Opens in Canvas"
            val parts = mutableListOf("${pct.roundToInt()}% complete")
            assignmentsLeft?.let { parts += "$it assignment${if (it == 1) "" else "s"} left" }
            return parts.joinToString(" · ")
        }
}

@Serializable private data class ClassesResponse(val linked: Boolean = false, val reason: String? = null, val classes: List<CanvasClass> = emptyList())
@Serializable private data class LaunchResponse(@SerialName("session_url") val sessionUrl: String? = null, @SerialName("fallback_url") val fallbackUrl: String? = null)

/** Live Canvas classes via the `canvas-classes` edge function. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudentClassesScreen(onBack: () -> Unit) {
    val session = LocalSession.current
    val c = Ahs.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<ClassesResponse?>(null) }
    var launching by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val canAccess = session.roles.any { it in setOf("STUDENT", "ADMIN", "EXEC") }

    suspend fun load() {
        if (!canAccess) return
        data = try {
            val res = supabase.functions.invoke("canvas-classes", body = buildJsonObject { })
            AppJson.decodeFromString<ClassesResponse>(res.bodyAsText())
        } catch (e: Exception) {
            ClassesResponse(linked = false, reason = e.friendlyMessage())
        }
    }
    LaunchedEffect(Unit) { load() }

    /** Mints a one-time Canvas session URL; falls back to the plain course URL. */
    fun launch(cls: CanvasClass) {
        if (launching != null || cls.pending == true) return
        launching = cls.courseId
        scope.launch {
            val res = runCatching {
                val r = supabase.functions.invoke("canvas-classes", body = buildJsonObject {
                    put("action", "launch")
                    put("course_id", cls.courseId)
                })
                AppJson.decodeFromString<LaunchResponse>(r.bodyAsText())
            }.getOrNull()
            context.openExternal(res?.sessionUrl ?: res?.fallbackUrl ?: cls.url)
            launching = null
        }
    }

    Scaffold(topBar = { AhsTopBar("My Classes", onBack = onBack) }, containerColor = c.surfaceBase) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; load(); refreshing = false } },
            modifier = Modifier.padding(pad).fillMaxSize(),
        ) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(260.dp),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text("Tap a class to jump straight into it in Canvas.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                }
                val d = data
                when {
                    !canAccess -> item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyState(Icons.Outlined.Info, "No access", "You don't have access to this tool.")
                    }
                    d == null -> item(span = { GridItemSpan(maxLineSpan) }) { CenteredProgress(Modifier.padding(top = 40.dp)) }
                    !d.linked -> item(span = { GridItemSpan(maxLineSpan) }) {
                        val email = session.profile?.email?.let { " ($it)" }.orEmpty()
                        EmptyState(
                            Icons.Outlined.Info, "We couldn't connect your Canvas account",
                            "Your portal email$email doesn't match a Canvas login. Ask the school office to link your account.",
                        )
                    }
                    d.classes.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyState(Icons.AutoMirrored.Outlined.LibraryBooks, "No active classes", "No active classes found in Canvas.")
                    }
                    else -> items(d.classes, key = { it.courseId }) { cls ->
                        ClassCard(cls, launching == cls.courseId) { launch(cls) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClassCard(cls: CanvasClass, launching: Boolean, onClick: () -> Unit) {
    val c = Ahs.colors
    val shape = RoundedCornerShape(12.dp)
    val pending = cls.pending == true
    Column(
        Modifier
            .clip(shape)
            .background(c.surfaceElevated)
            .border(1.dp, c.borderSubtle, shape)
            .clickable(enabled = !pending, onClick = onClick)
            .alpha(if (pending) 0.7f else 1f),
    ) {
        Box(Modifier.fillMaxWidth().height(110.dp).background(c.heritage)) {
            cls.imageUrl?.let {
                AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (pending) "COMING SOON" else "CANVAS", fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp, color = c.brandGold,
            )
            Text(cls.name, style = MaterialTheme.typography.titleMedium, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!pending) cls.completionPct?.let { ProgressTrack(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(cls.footer, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.weight(1f))
                if (!pending) {
                    Text(
                        if (launching) "Opening…" else "Continue →", style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium, color = c.accent,
                    )
                }
            }
        }
    }
}
