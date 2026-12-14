plugins { id("com.android.application") }

// MG4 Rescue: puts SAIC's home screen back. Separate from the driving screen so it still works if that one is broken
// (design/launcher-replacement.md, step 6). Signed by sign.sh, like the app.
android {
    namespace = "local.mg4drive.rescue"
    compileSdk = 35
    defaultConfig {
        applicationId = "local.mg4drive.rescue"
        minSdk = 28
        targetSdk = 28
        versionCode = 4
        versionName = "1.3"
    }
    lint { checkReleaseBuilds = false }
}
