pluginManagement {
    // Google's and Maven Central only, every plugin here being on one of
    // them: with the Gradle Plugin Portal after them, a Central that did not
    // give the file (most likely refusing, HTTP 429: DEVELOPMENT.md, "When
    // Maven Central refuses") sent Gradle there, whose marker POM for the Kotlin
    // Compose plugin 2.4.21 is other bytes than Central's (2fbd59de...
    // against the verified ee66712b..., both fetched 2026-12-01), and
    // dependency verification stopped 1.13.4's release build on main twice.
    repositories { google(); mavenCentral() }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        // spake2-android, libadb's pairing code, is NOT on Maven Central, as
        // libadb-android was not. Checked: a solrsearch for
        // a:spake2-android returns zero rows, and Maven Central has no folder
        // for io/github/muntashirakon or com/github/MuntashirAkon (404,
        // 2026-12-04). JitPack is the only distribution, and it does have
        // spake2-android 2.2.1 prebuilt. libadb itself is built here since
        // 1.14 (libadb/).
        //
        // For that group alone, and it from JitPack alone (Gradle's
        // exclusiveContent, "a Gradle Best Practice"): open to every group,
        // anything published to JitPack under a name another repository
        // also serves could be the one resolved - and F-Droid, resolving the
        // same, would build it into a release that reproduces.
        exclusiveContent {
            forRepository { maven { url = uri("https://jitpack.io") } }
            filter { includeGroup("com.github.MuntashirAkon.spake2-java") }
        }
    }
}

rootProject.name = "JemRec"
include(":app")
// The embedded ADB client, vendored with its fixes: libadb/build.gradle.kts.
include(":libadb")

// The shell-side daemon's plain-Java parts, under test on the JVM. The daemon
// itself is built by shellserver/build.sh; see shellserver/tests.
include(":daemon-tests")
project(":daemon-tests").projectDir = file("shellserver/tests")

// Lint's Android API-level check over the daemon's sources, at its own floor
// (Android 12). Nothing is built from it; see shellserver/lint.
include(":daemon-lint")
project(":daemon-lint").projectDir = file("shellserver/lint")

// The app's pure code - files that use nothing of Android - compiled alone,
// with no android.jar, and tested and mutated there. Nothing is built from it
// into the APK; see app/pure-tests.
include(":pure-tests")
project(":pure-tests").projectDir = file("app/pure-tests")
