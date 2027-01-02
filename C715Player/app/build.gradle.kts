plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.c715.player"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.c715.player"
        minSdk = 28; targetSdk = 30
        versionCode = 1; versionName = "1.0"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.3.1+2")
}
