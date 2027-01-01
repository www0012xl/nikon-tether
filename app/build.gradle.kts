import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Bump both values for every published round: versionCode must strictly increase so Android
// accepts the APK as an upgrade, versionName is what the system settings screen shows.
val appVersionCode = 33
val appVersionName = "3.12"

android {
    namespace = "com.tether.d7100"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tether.d7100"
        minSdk = 29
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the debug key so the APK can be installed directly with adb.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}

// Exports the built APKs next to the repo under a versioned name, so the files handed out can
// never keep saying v1.0 while the code has moved on. Run:
//   ./gradlew :app:exportReleaseApk :app:exportDebugApk
val exportDir = rootProject.projectDir.parentFile
tasks.register("exportReleaseApk") {
    group = "distribution"
    description = "Copies app-release.apk to ../Tether-v<versionName>-release.apk"
    dependsOn("assembleRelease")
    doLast {
        val src = layout.buildDirectory.file("outputs/apk/release/app-release.apk").get().asFile
        val dst = File(exportDir, "Tether-v$appVersionName-release.apk")
        src.copyTo(dst, overwrite = true)
        println("Exported ${dst.absolutePath}")
    }
}
tasks.register("exportDebugApk") {
    group = "distribution"
    description = "Copies app-debug.apk to ../Tether-v<versionName>-debug.apk"
    dependsOn("assembleDebug")
    doLast {
        val src = layout.buildDirectory.file("outputs/apk/debug/app-debug.apk").get().asFile
        val dst = File(exportDir, "Tether-v$appVersionName-debug.apk")
        src.copyTo(dst, overwrite = true)
        println("Exported ${dst.absolutePath}")
    }
}
