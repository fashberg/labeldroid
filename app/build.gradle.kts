plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.github.triplet.play")
}

// Fester Schlüssel: auf GitHub aus den Secrets, sonst aus ~/.android/labeldroid-signing.properties. Ohne beides wird mit dem
// Debug-Schlüssel signiert, damit jeder bauen kann.
val signing: Map<String, String>? = providers.environmentVariable("SIGNING_KEYSTORE").orNull?.takeIf { it.isNotEmpty() }?.let {
    mapOf("storeFile" to it, "password" to providers.environmentVariable("SIGNING_PASSWORD").get(), "alias" to "labeldroid")
} ?: providers.fileContents(layout.projectDirectory.file(System.getProperty("user.home") + "/.android/labeldroid-signing.properties"))
    .asText.orNull?.lines()?.filter { '=' in it }?.associate { it.substringBefore('=') to it.substringAfter('=').trim() }

// Google Play: Texte und Grafiken in src/main/play, Zugang über ein Dienstkonto (nicht im Repo), siehe publish-play.sh.
play {
    val account = rootProject.file("play-service-account.json")
    enabled.set(account.exists())
    if (account.exists()) serviceAccountCredentials.set(account)
    track.set("internal")
    releaseName.set(provider { android.defaultConfig.versionName })
    defaultToAppBundles.set(true)
}

android {
    namespace = "de.ashberg.labeldroid"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "de.ashberg.labeldroid"
        minSdk = 26
        targetSdk = 36
        versionCode = 43
        versionName = "1.18.3"
        // 32-Bit-x86 gibt es auf Telefonen nicht; die Bibliotheken der Texterkennung wären nur Ballast.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        signing?.let { k ->
            create("fixed") {
                storeFile = file(k.getValue("storeFile"))
                storePassword = k.getValue("password")
                keyAlias = k.getValue("alias")
                keyPassword = k.getValue("password")
            }
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("fixed") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.03.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("com.google.zxing:core:3.5.4")
    implementation("androidx.camera:camera-camera2:1.6.2")
    implementation("androidx.camera:camera-lifecycle:1.6.2")
    implementation("androidx.camera:camera-view:1.6.2")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("com.caverock:androidsvg-aar:1.4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("com.google.android.apps.common.testing.accessibility.framework:accessibility-test-framework:4.1.1")
    androidTestImplementation("com.google.guava:guava:33.3.1-android")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
