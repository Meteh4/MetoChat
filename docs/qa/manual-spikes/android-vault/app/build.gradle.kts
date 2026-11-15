plugins { id("com.android.application") }

android {
    namespace = "com.metoly.manualvault"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.metoly.manualvault"
        minSdk = 24
        targetSdk = 37
        versionCode = 3
        versionName = "1.2-spike"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}
