package org.americanheritageschool.app.core

import android.content.Context
import android.content.SharedPreferences
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.providers.Azure
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.auth.status.SessionSource
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Count
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonPrimitive

/**
 * Signed-in identity, campus selection and DB-driven navigation.
 * Kotlin counterpart of use-user.ts + use-campus.ts + use-nav.ts and the
 * campus-pinning rules in src/app/app/layout.tsx (and of the iOS AppSession).
 */
class AppSession(context: Context) {
    enum class Phase { Loading, SignedOut, SignedIn }

    private val prefs: SharedPreferences = context.getSharedPreferences("ahs_prefs", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var phase by mutableStateOf(Phase.Loading); private set
    var userId by mutableStateOf<String?>(null); private set
    var profile by mutableStateOf<Profile?>(null); private set
    var membership by mutableStateOf<Membership?>(null); private set
    var campuses by mutableStateOf<List<Campus>>(emptyList()); private set
    var sections by mutableStateOf<List<NavSection>>(emptyList()); private set
    var navLoading by mutableStateOf(true); private set
    var unreadCount by mutableIntStateOf(0); private set

    var selectedCampus by mutableStateOf(prefs.getString(CAMPUS_KEY, null) ?: "AHOHS"); private set

    /** Mirrors the web's theme toggle: system / light / dark. */
    var theme by mutableStateOf(prefs.getString(THEME_KEY, null) ?: "system"); private set

    val roles: List<String> get() = membership?.roles ?: emptyList()
    val isStaff: Boolean get() = roles.any { it in Roles.staff }
    val isSelfServe: Boolean get() = membership?.selfServeTools == true
    val allItems: List<NavItem> get() = sections.flatMap { it.items }

    /**
     * Counselors / student-support / registrar are campus-exclusive; the
     * campus selector is hidden for them and the campus is pinned.
     */
    val pinnedCampus: String?
        get() {
            val afOnly = roles.any { it in setOf("SCHOOL_COUNSELOR", "STUDENT_SUPPORT_ADMIN", "STUDENT_SUPPORT_SPECIALIST", "REGISTRAR") } &&
                !isStaff && !isSelfServe
            val ohsOnly = "OHS_COUNSELOR" in roles && !isStaff
            return when {
                afOnly && ohsOnly -> null
                afOnly -> "AF"
                ohsOnly -> "AHOHS"
                else -> null
            }
        }

    val effectiveCampus: String get() = pinnedCampus ?: selectedCampus
    val showsCampusPicker: Boolean get() = isStaff && pinnedCampus == null

    private var started = false

    // MARK: - Lifecycle

    fun start() {
        if (started) return
        started = true
        scope.launch {
            auth.sessionStatus.collect { status ->
                when (status) {
                    is SessionStatus.Authenticated -> {
                        // Token refreshes re-emit Authenticated; only a new or
                        // changed user needs the identity reloaded.
                        val uid = status.session.user?.id?.lowercase()
                        val fresh = phase != Phase.SignedIn || uid != userId ||
                            status.source is SessionSource.UserChanged
                        if (status.source !is SessionSource.Refresh && fresh) {
                            status.session.user?.let { loadIdentity(it) }
                        }
                    }
                    is SessionStatus.NotAuthenticated -> clear()
                    is SessionStatus.RefreshFailure -> Unit // keeps retrying; stay put
                    SessionStatus.Initializing -> Unit
                }
            }
        }
    }

    private fun clear() {
        userId = null; profile = null; membership = null
        campuses = emptyList(); sections = emptyList(); unreadCount = 0
        phase = Phase.SignedOut
    }

    // MARK: - Sign in / out (src/app/login/page.tsx)

    /** Opens Microsoft in a Custom Tab; the result arrives through [onExternalSignIn]. */
    suspend fun signInWithMicrosoft() {
        auth.signInWith(Azure, redirectUrl = "${Config.AUTH_SCHEME}://${Config.AUTH_HOST}") {
            scopes.addAll(listOf("email", "profile", "openid"))
        }
    }

    /** Called once the deep link from the Microsoft sign-in has been exchanged for a session. */
    fun onExternalSignIn() {
        scope.launch { auth.currentUserOrNull()?.let { ensureProfile(it) } }
    }

    suspend fun sendFamilyCode(email: String) {
        auth.signInWith(OTP) {
            this.email = email
            createUser = true
        }
    }

    suspend fun verifyFamilyCode(email: String, code: String) {
        auth.verifyEmailOtp(type = OtpType.Email.EMAIL, email = email, token = code)
        auth.currentUserOrNull()?.let { ensureProfile(it) }
    }

    suspend fun signOut() {
        runCatching { auth.signOut() }
        // The web views keep their own copy of the session in localStorage.
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies(null)
        clear()
    }

    /**
     * src/lib/ensure-profile.ts — create the profile row, then claim any
     * invitation or guardian membership. Both RPCs take identity from the JWT.
     */
    private suspend fun ensureProfile(user: UserInfo) {
        val uid = user.id.lowercase()
        val existing = runCatching {
            db.from("profiles").select(Columns.list("id", "full_name", "email", "avatar_url")) {
                filter { eq("id", uid) }
                limit(1)
            }.decodeList<Profile>()
        }.getOrDefault(emptyList())
        if (existing.isEmpty()) {
            val meta = user.userMetadata
            fun str(key: String) = runCatching { meta?.get(key)?.jsonPrimitive?.content }.getOrNull()
            val row = Profile(
                id = uid,
                fullName = str("full_name") ?: str("name"),
                email = user.email,
                avatarUrl = str("avatar_url") ?: str("picture"),
            )
            runCatching { db.from("profiles").insert(row) }
        }
        runCatching { db.rpc("accept_my_invitations") }
        runCatching { db.rpc("claim_parent_membership") }
        loadIdentity(user)
    }

    // MARK: - Identity (use-user.ts)

    private suspend fun loadIdentity(user: UserInfo) {
        val uid = user.id.lowercase()
        if (phase != Phase.SignedIn) phase = Phase.Loading

        val profilesReq = scope.async {
            runCatching {
                db.from("profiles").select(Columns.list("id", "full_name", "email", "avatar_url")) {
                    filter { eq("id", uid) }
                    limit(1)
                }.decodeList<Profile>()
            }.getOrDefault(emptyList())
        }
        val membershipReq = scope.async { fetchMembership(uid) }
        val profiles = profilesReq.await()
        var member = membershipReq.await()

        // A session can outlive the sign-in that created it, so someone invited
        // after their last real sign-in would see an empty portal. Claiming here
        // is idempotent and takes roles from the invitation, never the caller.
        if (profiles.isNotEmpty() && member == null) {
            if (runCatching { db.rpc("accept_my_invitations") }.isSuccess) {
                member = fetchMembership(uid)
            }
        }

        userId = uid
        profile = profiles.firstOrNull()
        membership = member
        phase = Phase.SignedIn

        if (selfServeFirstRun) storeCampus("all")
        val c = scope.async { loadCampuses() }
        val n = scope.async { loadNav() }
        val u = scope.async { refreshUnread() }
        c.await(); n.await(); u.await()
    }

    private suspend fun fetchMembership(uid: String): Membership? = runCatching {
        db.from("organization_memberships").select {
            filter {
                eq("user_id", uid)
                eq("is_active", true)
            }
            limit(1)
        }.decodeList<Membership>().firstOrNull()
    }.getOrNull()

    /**
     * A self-serve user who never picked a campus starts on "All campuses";
     * the AHOHS default would hide their AF-scoped tools.
     */
    private val selfServeFirstRun: Boolean
        get() = isSelfServe && pinnedCampus == null && prefs.getString(CAMPUS_KEY, null) == null

    // MARK: - Campus (use-campus.ts)

    private suspend fun loadCampuses() {
        val orgId = membership?.organizationId ?: run { campuses = emptyList(); return }
        campuses = runCatching {
            db.from("campuses").select(Columns.list("id", "name", "code")) {
                filter { eq("organization_id", orgId) }
                order("code", Order.ASCENDING)
            }.decodeList<Campus>()
        }.getOrDefault(emptyList())
    }

    fun selectCampus(code: String) {
        if (code == selectedCampus && prefs.getString(CAMPUS_KEY, null) != null) return
        storeCampus(code)
        scope.launch { loadNav() }
    }

    private fun storeCampus(code: String) {
        selectedCampus = code
        prefs.edit { putString(CAMPUS_KEY, code) }
    }

    fun selectTheme(value: String) {
        theme = value
        prefs.edit { putString(THEME_KEY, value) }
    }

    // MARK: - Navigation (use-nav.ts)

    suspend fun loadNav() {
        navLoading = true
        try {
            val campus = effectiveCampus
            val passCampus = { t: Tool -> t.campusScope == null || campus == "all" || t.campusScope == campus }

            // SUPER_ADMIN sees every tool, still campus-filtered.
            if ("SUPER_ADMIN" in roles) {
                val all = runCatching {
                    db.from("tools").select { order("sort_order", Order.ASCENDING) }.decodeList<Tool>()
                }.getOrDefault(emptyList())
                sections = group(disambiguate(all.filter(passCampus).map { NavItem(it, true) }))
                return
            }

            val myRoles = roles
            val uid = userId
            val roleToolsReq = scope.async {
                if (myRoles.isEmpty()) emptyList() else runCatching {
                    db.from("role_tools").select(Columns.list("tool_id", "can_write")) {
                        filter {
                            isIn("role", myRoles)
                            eq("can_read", true)
                        }
                    }.decodeList<RoleToolRow>()
                }.getOrDefault(emptyList())
            }
            val grantsReq = scope.async {
                if (uid == null) emptyList() else runCatching {
                    db.from("tool_user_grants").select(Columns.list("tool_id", "can_write")) {
                        filter { eq("user_id", uid) }
                    }.decodeList<RoleToolRow>()
                }.getOrDefault(emptyList())
            }
            val roleTools = roleToolsReq.await()
            val grants = grantsReq.await()

            val writeMap = mutableMapOf<String, Boolean>()
            for (r in roleTools + grants) writeMap[r.toolId] = r.canWrite || (writeMap[r.toolId] ?: false)
            if (writeMap.isEmpty()) { sections = emptyList(); return }

            val tools = runCatching {
                db.from("tools").select {
                    filter { isIn("id", writeMap.keys.toList()) }
                    order("sort_order", Order.ASCENDING)
                }.decodeList<Tool>()
            }.getOrDefault(emptyList())
            val granted = grants.map { it.toolId }.toSet()
            val items = tools
                .filter { it.accessMode != "user_only" || it.id in granted }
                .filter(passCampus)
                .map { NavItem(it, writeMap[it.id] ?: false) }
            sections = group(disambiguate(items))
        } finally {
            navLoading = false
        }
    }

    fun refresh() { scope.launch { loadNav() } }

    // MARK: - Notifications badge

    suspend fun refreshUnread() {
        if (userId == null) { unreadCount = 0; return }
        val count = runCatching {
            db.from("app_notifications").select(Columns.list("id")) {
                head = true
                count(Count.EXACT)
                filter { exact("read_at", null) }
            }.countOrNull()
        }.getOrNull()
        unreadCount = count?.toInt() ?: 0
    }

    companion object {
        private const val CAMPUS_KEY = "ahs_selected_campus"
        private const val THEME_KEY = "ahs_theme"

        /**
         * On "All Campuses", campus-scoped twins share a label; suffix the campus
         * only where labels actually collide.
         */
        fun disambiguate(items: List<NavItem>): List<NavItem> {
            val counts = items.groupingBy { it.tool.label }.eachCount()
            return items.map { item ->
                val scope = item.tool.campusScope
                if (scope == null || (counts[item.tool.label] ?: 0) <= 1) item
                else item.copy(tool = item.tool.copy(label = "${item.tool.label} (${Campuses.short[scope] ?: scope})"))
            }
        }

        fun group(items: List<NavItem>): List<NavSection> =
            items.groupBy { it.tool.section }.map { (section, list) -> NavSection(section, list) }
    }
}
