// Top-level build file. The Kotlin plugins pin KGP to the version supabase-kt
// is built with; AGP's built-in Kotlin picks it up from here.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}
