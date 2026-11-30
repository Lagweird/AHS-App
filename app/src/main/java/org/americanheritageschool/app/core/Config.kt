package org.americanheritageschool.app.core

import android.net.Uri

/**
 * The same values the website reads from NEXT_PUBLIC_* env vars.
 * The publishable key is safe to ship in a client: every boundary is RLS
 * and edge-function checks, exactly as on the web.
 */
object Config {
    const val SUPABASE_URL = "https://ugdarahfbmiqpcvrsbsg.supabase.co"
    const val SUPABASE_KEY = "sb_publishable_Dtsm5UETmxlBH10R27xQFQ_BtDWnui2"

    /** The live portal. Tools that aren't native yet open here, signed in. */
    const val WEB_ORIGIN = "https://app.americanheritageschool.org"
    val webHost: String = Uri.parse(WEB_ORIGIN).host!!
    val supabaseHost: String = Uri.parse(SUPABASE_URL).host!!

    /** Linked from the sign-in screen and Account tab (Play policy: privacy policy in-app). */
    const val PRIVACY_POLICY = "https://americanheritageschool.org/privacy"

    /**
     * OAuth comes back to the app on this URL. It must be listed under
     * Supabase → Authentication → URL Configuration → Redirect URLs.
     * The iOS app uses the same one.
     */
    const val AUTH_SCHEME = "ahsapp"
    const val AUTH_HOST = "auth-callback"

    /** supabase-js stores its session under `sb-<project ref>-auth-token`. */
    val webSessionStorageKey: String = "sb-${supabaseHost.substringBefore('.')}-auth-token"
}
