// ═══════════════════════════════════════════════════════════════
// SENTINEL X V12.0 — Root build.gradle.kts
// ═══════════════════════════════════════════════════════════════
plugins {
    id("com.android.application") version "8.2.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.22" apply false
    id("com.google.devtools.ksp") version "1.9.22-1.0.17" apply false
}

// Clean Task (Format Gradle 8+)
tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
