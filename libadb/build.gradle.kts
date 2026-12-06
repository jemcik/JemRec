// libadb-android, vendored: the embedded ADB client (SPAKE2 pairing, TLS, the
// shell stream). Upstream: github.com/MuntashirAkon/libadb-android, tag 3.1.1,
// commit c849886 (2025-12-08) - the sources JitPack's 3.1.1 AAR was built
// from, the same classes. Dual licensed GPL-3.0-or-later OR Apache-2.0; JemRec
// takes it under Apache-2.0 (NOTICE.md). The licence texts are in COPYING and
// LICENSES/, as upstream ships them.
//
// WHY VENDORED. Its open() waited for adbd's answer with one bare wait(): an
// answer handled before the wait began woke nobody, and the open waited until
// the connection was closed - the proof of every new connection timed out in
// 10 s and the connect failed (the Android 16 AVD, 2026-12-04; upstream PR #36,
// a Honor on Android 17). Upstream's master is where it was on 2025-12-08
// (what was pushed on 2026-06-02 was force-pushed off an hour later), and
// that fix waits there as a pull request. Every change to the sources is in
// PATCHES.md and marked PATCHED at the site; the rest is the tag's, byte for
// byte (VerbatimTest).
plugins {
    id("com.android.library")
}

android {
    namespace = "io.github.muntashirakon.adb"

    // As the app: one compileSdk, one floor (app/build.gradle.kts says why).
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    buildToolsVersion = "36.0.0"

    defaultConfig {
        minSdk = 31
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The app's gate: any warning fails it. What is off for upstream's code,
    // and why, is in lint.xml.
    lint {
        lintConfig = file("lint.xml")
        warningsAsErrors = true
        abortOnError = true
    }

    testOptions {
        // android.util.Log and android.os.Build answer with defaults on the
        // JVM, as in the app's tests.
        unitTests.isReturnDefaultValues = true
    }
}

// Compiled by JDK 21 whatever JDK runs Gradle. This module is the one Java
// source Gradle compiles into the APK, and javac's bytes follow its major:
// the daemon's sources gave dex files 264 bytes apart on JDK 17 and 21
// (shellserver/build.sh, which refuses another major for the same reason),
// and F-Droid builds on 21 and must reproduce the APK signed here ("Mismatched
// Toolchains", f-droid.org/docs/Reproducible_Builds). Gradle ran on JDK 25 here
// twice when Android Studio pinned its daemon (2026-10-31, 2026-11-07). Android
// recommends naming the toolchain (developer.android.com/build/jdks). Gradle
// finds an installed 21 on its own (JAVA_HOME, macOS's java_home list, SDKMAN,
// ...); it downloads none - no toolchain repository is set.
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

// javac's warnings fail the build, as the app's Kotlin warnings and lint's
// do, unchecked ones too (none, 2026-12-06). Two stay out, both upstream's,
// whose files stay as the tag has them (PATCHES.md). dep-ann is off:
// "deprecated item is not annotated with @Deprecated", for A_SYNC,
// deprecated in AdbProtocol.java's Javadoc alone - in every build until
// 1.15.1. Deprecation stays javac's one-line note, which -Werror does not
// count: five uses, measured with -Xlint:deprecation on 2026-12-06 - A_SYNC
// once, and in AdbMdns NsdManager.resolveService and NsdServiceInfo.getHost,
// deprecated in API 34 (the SDK's api-versions.xml).
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-Werror", "-Xlint:unchecked", "-Xlint:-dep-ann"))
}

// VerbatimTest reads UPSTREAM.sha256 and the files it lists from this folder,
// none of them an input of the test task: named here, an edit to one runs
// the test again, where Gradle would call it up to date and skip it.
tasks.withType<Test>().configureEach {
    inputs.file("UPSTREAM.sha256").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file("COPYING").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("LICENSES").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("src").withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    // Upstream's, at the versions the app's graph already resolves and
    // verifies: annotations (1.11.0; upstream asked 1.9.1), BouncyCastle as
    // the app pins it (1.87, for its advisories; upstream asked 1.81), and
    // SPAKE2 for pairing (JitPack).
    implementation("androidx.annotation:annotation:1.11.0")
    implementation("org.bouncycastle:bcprov-jdk15to18:1.87")
    implementation("com.github.MuntashirAkon.spake2-java:spake2-android:2.2.1")

    testImplementation("junit:junit:4.13.2")
}
