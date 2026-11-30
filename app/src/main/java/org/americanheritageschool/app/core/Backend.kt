package org.americanheritageschool.app.core

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.FlowType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.serializer.KotlinXSerializer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/** Shared JSON settings: PostgREST rows carry more columns than the app declares. */
val AppJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}

/**
 * Singleton client — the Kotlin twin of `getSupabase()` in src/lib/supabase/client.ts.
 * Only Auth, PostgREST and Functions are installed (no Realtime/Storage), like the iOS app.
 */
val supabase: SupabaseClient = createSupabaseClient(Config.SUPABASE_URL, Config.SUPABASE_KEY) {
    defaultSerializer = KotlinXSerializer(AppJson)
    install(Auth) {
        flowType = FlowType.PKCE
        scheme = Config.AUTH_SCHEME
        host = Config.AUTH_HOST
    }
    install(Postgrest)
    install(Functions)
}

val db get() = supabase.postgrest
val auth get() = supabase.auth

/** Postgres timestamps arrive with or without fractional seconds and offsets. */
object Iso {
    fun parse(s: String?): Instant? {
        if (s.isNullOrBlank()) return null
        return runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()
            ?: runCatching { Instant.parse(s) }.getOrNull()
    }

    fun now(): String = DateTimeFormatter.ISO_INSTANT.format(Instant.now())
}

/**
 * Runs [transform] on every element at once and returns results in order,
 * so screens wait for the slowest query instead of the sum.
 */
suspend fun <T, R> concurrentMap(items: List<T>, transform: suspend (T) -> R): List<R> =
    coroutineScope { items.map { async { transform(it) } }.awaitAll() }
