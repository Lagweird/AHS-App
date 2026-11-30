package org.americanheritageschool.app.core

import android.net.Uri
import kotlinx.serialization.Serializable

/**
 * A place in the portal. Routes are the web's paths (`tools.route`,
 * notification URLs), so the same row in the database drives the web,
 * iOS and Android apps.
 */
@Serializable
data class Destination(val path: String, val title: String) {

    /** Tools rebuilt natively. Everything else opens the live page in a signed-in web view. */
    enum class Native { ParentProgress, Inbox, StudentAssignments, StudentClasses, MentorDirectory }

    val native: Native?
        get() = when (Uri.parse(path).path ?: path) {
            "/app/parent/overview" -> Native.ParentProgress
            "/app/parent/inbox" -> Native.Inbox
            "/app/student/assignments" -> Native.StudentAssignments
            "/app/student/classes" -> Native.StudentClasses
            "/app/mentor/directory" -> Native.MentorDirectory
            else -> null
        }

    val isExternal: Boolean get() = path.startsWith("http://") || path.startsWith("https://")

    /** Absolute URL for the web view or the browser. */
    val url: String get() = if (isExternal) path else Config.WEB_ORIGIN + (if (path.startsWith("/")) path else "/$path")

    companion object {
        /** Same-origin absolute links (e.g. from notification emails) become app paths. */
        fun of(path: String, title: String): Destination {
            val u = Uri.parse(path)
            if (u.host == Config.webHost) {
                var p = u.encodedPath.orEmpty()
                u.encodedQuery?.let { p += "?$it" }
                return Destination(p.ifEmpty { "/app" }, title)
            }
            return Destination(path, title)
        }

        fun of(item: NavItem) = of(item.tool.route, item.tool.label)
    }
}
