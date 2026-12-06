plugins {
    // AGP 9 compiles Kotlin itself - there is no separate kotlin-android
    // plugin here on purpose. The Compose compiler is still its own plugin.
    id("com.android.application") version "9.5.3" apply false
    // libadb/, the vendored ADB client: one AGP, as the app's.
    id("com.android.library") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    // Only for app/pure-tests, which is plain JVM: the app's pure files
    // compiled with no Android at all. The Compose plugin's version: AGP asks
    // for Kotlin 2.2.10 and gets this one (./gradlew buildEnvironment,
    // 2026-11-01; 2.5.0 on 2026-12-06), so the app and that module compile
    // with one Kotlin.
    id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false
}
