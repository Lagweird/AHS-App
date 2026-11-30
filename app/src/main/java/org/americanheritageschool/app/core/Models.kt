package org.americanheritageschool.app.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant

// Row types mirror src/lib/types.ts. Only the columns the app reads are
// declared; extra PostgREST columns are ignored (AppJson.ignoreUnknownKeys).

@Serializable
data class Profile(
    val id: String,
    @SerialName("full_name") val fullName: String? = null,
    val email: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
)

@Serializable
data class Membership(
    val id: String,
    @SerialName("organization_id") val organizationId: String,
    @SerialName("user_id") val userId: String,
    val roles: List<String> = emptyList(),
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("can_impersonate") val canImpersonate: Boolean? = null,
    @SerialName("self_serve_tools") val selfServeTools: Boolean? = null,
)

@Serializable
data class Campus(val id: String, val name: String, val code: String)

@Serializable
data class Tool(
    val id: String,
    val key: String,
    val label: String,
    val section: String,
    val route: String,
    val icon: String? = null,
    @SerialName("sort_order") val sortOrder: Int = 0,
    @SerialName("access_mode") val accessMode: String? = null,
    @SerialName("campus_scope") val campusScope: String? = null,
)

/** A tool as it appears in the nav, with the caller's write permission. */
data class NavItem(val tool: Tool, val canWrite: Boolean) {
    val id: String get() = tool.id
}

data class NavSection(val section: String, val items: List<NavItem>)

@Serializable
data class RoleToolRow(
    @SerialName("tool_id") val toolId: String,
    @SerialName("can_write") val canWrite: Boolean = false,
)

@Serializable
data class AppNotification(
    val id: String,
    val source: String = "app",
    val event: String = "",
    val title: String,
    val body: String? = null,
    val url: String? = null,
    @SerialName("read_at") val readAt: String? = null,
    @SerialName("email_status") val emailStatus: String? = null,
    @SerialName("created_at") val createdAt: String,
) {
    val created: Instant get() = Iso.parse(createdAt) ?: Instant.EPOCH
    val isUnread: Boolean get() = readAt == null
}

@Serializable
data class Student(
    val id: String,
    @SerialName("first_name") val firstName: String? = null,
    @SerialName("last_name") val lastName: String? = null,
    val grade: String? = null,
    @SerialName("household_id") val householdId: String? = null,
) {
    val fullName: String get() = listOfNotNull(firstName, lastName).joinToString(" ")
}

@Serializable
data class LmsCourse(val id: String, val title: String, val subject: String? = null)

@Serializable
data class LmsSection(
    val id: String,
    @SerialName("release_id") val releaseId: String,
    val course: LmsCourse,
)

/** `lms_enrollments` with `section:lms_sections(*, course:lms_courses(*))` embedded. */
@Serializable
data class LmsEnrollment(
    val id: String,
    @SerialName("section_id") val sectionId: String,
    val section: LmsSection,
) {
    companion object {
        const val SELECT = "*, section:lms_sections(*, course:lms_courses(*))"
    }
}

@Serializable
data class MentorDirectoryEntry(
    val id: String,
    @SerialName("full_name") val fullName: String,
    @SerialName("staff_title") val staffTitle: String? = null,
    @SerialName("contact_them_for") val contactThemFor: String? = null,
    val email: String? = null,
    val phone: String? = null,
    @SerialName("booking_link") val bookingLink: String? = null,
    @SerialName("weekly_availability") val weeklyAvailability: String? = null,
    @SerialName("is_mentor") val isMentor: Boolean = false,
)

// MARK: - Constants (src/lib/constants.ts)

object Campuses {
    val options: List<Pair<String, String>> = listOf(
        "all" to "All Campuses",
        "AF" to "American Fork",
        "SLC" to "Salt Lake",
        "AHOHS" to "Online High School",
        "AHW" to "AH Worldwide",
    )

    val short = mapOf("AF" to "AF", "SLC" to "SLC", "AHOHS" to "OHS", "AHW" to "AHW")

    fun label(code: String): String = options.firstOrNull { it.first == code }?.second ?: code
}

object Roles {
    val staff = setOf(
        "SUPER_ADMIN", "EXEC", "ENROLLMENT", "MARKETING", "FINANCE", "ADMIN", "STAFF",
        "TEACHER", "INSTRUCTIONAL_DESIGN", "SITE_ADMIN",
    )

    private val labels = mapOf(
        "SUPER_ADMIN" to "Super Admin", "ADMIN" to "Admin", "STAFF" to "Staff", "TEACHER" to "Teacher",
        "PARENT" to "Parent", "STUDENT" to "Student", "SCHOOL_COUNSELOR" to "School Counselor",
        "OHS_COUNSELOR" to "OHS Counselor", "STUDENT_SUPPORT_ADMIN" to "Student Support Admin",
        "STUDENT_SUPPORT_SPECIALIST" to "Student Support Specialist", "EXEC" to "Executive",
        "ENROLLMENT" to "Enrollment", "MARKETING" to "Marketing", "FINANCE" to "Finance",
        "INSTRUCTIONAL_DESIGN" to "Instructional Design", "MENTOR" to "Live Mentor",
        "ACCOMMODATIONS_SPECIALIST" to "Accommodations Specialist", "REGISTRAR" to "Registrar",
        "SITE_ADMIN" to "Site Administrator", "FRONT_OFFICE" to "Front Office",
    )

    fun label(role: String): String = labels[role] ?: role
}

/** src/lib/notifications.ts NOTIFICATION_SOURCES */
object NotificationSources {
    private val labels = mapOf(
        "project_queue" to "Project Queue",
        "student_support" to "Student Support",
        "advisement" to "Advisement",
        "course_catalog" to "Course Catalog",
        "enrollment" to "Enrollment",
        "command_center" to "Command Center",
        "widgets" to "Widget Studio",
        "website" to "Website",
        "app" to "Portal",
    )

    fun label(source: String): String = labels[source] ?: "Portal"
}
