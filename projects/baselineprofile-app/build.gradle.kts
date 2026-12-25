import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.compose.compiler)
}

val androidCompileSDK: String by project
val androidMinSDK: String by project

android {
    namespace = "org.koin.baselineprofile.app"
    compileSdk = androidCompileSDK.toInt()

    defaultConfig {
        applicationId = "org.koin.baselineprofile.app"
        minSdk = androidMinSDK.toInt()
        targetSdk = androidCompileSDK.toInt()
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
    }
}

dependencies {
    implementation(project(":android:koin-android"))
    implementation(project(":android:koin-androidx-startup"))
    implementation(project(":core:koin-core-viewmodel"))
    implementation(project(":compose:koin-compose"))
    implementation(project(":compose:koin-compose-viewmodel"))
    implementation(libs.android.activity.compose)
    implementation(libs.jb.composeFoundation)
}
