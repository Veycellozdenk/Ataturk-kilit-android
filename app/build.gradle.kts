plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.bizozdenkiz.kilit"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.bizozdenkiz.kilit"
        minSdk = 26; targetSdk = 35
        versionCode = 100 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0); versionName = "1.0"
    }
    // Sabit imza: her derleme aynı anahtarla imzalanır, telefondaki uygulama silinmeden güncellenebilir.
    signingConfigs { getByName("debug") { val f = file("sabit.keystore"); if (f.exists()) { storeFile = f; storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android" } } }
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // Cihaz üzerinde kişi ayırma (3B derinlik parallax); model APK içinde, internet gerekmez.
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
}
