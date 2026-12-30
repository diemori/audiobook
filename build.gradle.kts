buildscript {
    // AGP bundles its own Kotlin; keep it in step with the Compose compiler plugin.
    dependencies { classpath(libs.kotlin.gradle) }
}
plugins {
    alias(libs.plugins.android) apply false
    alias(libs.plugins.compose) apply false
    alias(libs.plugins.ksp) apply false
}
