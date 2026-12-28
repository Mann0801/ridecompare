plugins { id("com.android.application") }

// The Ola Maps key lives in local.properties (not in git). Without it, search falls back to free sources.
val olaKey: String = rootProject.file("local.properties").takeIf { it.exists() }?.readLines()
    ?.firstOrNull { it.startsWith("OLA_MAPS_KEY=") }?.substringAfter("=")?.trim() ?: ""

android {
    namespace = "app.ridecompare"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.ridecompare"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        buildConfigField("String", "OLA_MAPS_KEY", "\"$olaKey\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
