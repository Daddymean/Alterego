plugins { id("com.android.application") version "9.1.1" }
android {
    namespace = "com.ghost.preflight"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.ghost.preflight.romlab20261227"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "1.0-metadata-hold"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
