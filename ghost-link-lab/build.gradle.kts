plugins { alias(libs.plugins.android.application) }
android {
    namespace = "com.example.ghostlinklab"
    compileSdk { version = release(36) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.aistudio.mirrorpersona.zkvypw.ghostlinklab20261227"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "1.0-lab"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    sourceSets.getByName("main").kotlin.srcDir("../app/src/main/java/com/example/data/companion")
}
dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
