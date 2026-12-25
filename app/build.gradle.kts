import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.example.pdfunlock"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.pdfunlock"
        minSdk = 24
        targetSdk = 35
        // phones only; leaving out x86 keeps the OCR library small
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
        versionCode = 22
        versionName = "2.20"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// OCR language files (Bengali and English) are downloaded once while building
val tessdata by tasks.registering {
    val folder = layout.projectDirectory.dir("src/main/assets/tessdata").asFile
    doLast {
        folder.mkdirs()
        for (lang in listOf("ben", "eng")) {
            val target = folder.resolve("$lang.traineddata")
            if (target.length() > 0) continue
            val part = folder.resolve("$lang.part")
            URI("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/$lang.traineddata")
                .toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            check(part.renameTo(target)) { "Could not save $lang.traineddata" }
        }
    }
}
tasks.named("preBuild") { dependsOn(tessdata) }

dependencies {
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
}
