plugins { id("com.android.application") }

android {
    namespace = "local.mg4drive"
    compileSdk = 35
    defaultConfig {
        applicationId = "local.mg4drive"
        minSdk = 28 // MG4 head unit is AAOS 9
        targetSdk = 28
        versionCode = 55
        versionName = "5.4.2"
    }
    // Release APK comes out unsigned; sign.sh signs it with the platform key.
    // targetSdk 28 + system permissions trip fatal release lint checks.
    lint { checkReleaseBuilds = false }
}

dependencies { testImplementation("junit:junit:4.13.2") }
