import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.androidxBaselineprofile)
}

val androidCompileSDK : String by project
val androidMinSDK : String by project

android {
    namespace = "org.koin.android"
    compileSdk = androidCompileSDK.toInt()
    defaultConfig {
        minSdk = androidMinSDK.toInt()
        consumerProguardFiles("consumer-rules.pro")
    }
    buildFeatures {
        buildConfig = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
    publishing {
        singleVariant("release") {}
    }
}

tasks.withType<KotlinCompile>().all {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
    }
}

dependencies {
    api(project(":core:koin-core"))
    api(project(":core:koin-core-viewmodel"))
    api(libs.android.appcompat)
    api(libs.android.activity)
    api(libs.android.fragment)
    api(libs.androidx.viewmodel)
    baselineProfile(project(":baselineprofile"))

    // tests
    testImplementation(project(":core:koin-test"))
    testImplementation(project(":core:koin-test-junit4"))
    testImplementation(libs.kotlin.test)
    testImplementation(libs.test.junit)
    testImplementation(libs.test.mockito)
    testImplementation(libs.test.mockk)
    testImplementation(libs.test.robolectric)
}

// android sources
val sourcesJar: TaskProvider<Jar> by tasks.registering(Jar::class) {
    archiveClassifier.set("sources")
    from(android.sourceSets.map { it.java.srcDirs })
}

baselineProfile {
    // koin-core is a pure JVM JAR and cannot bundle baseline-prof.txt directly,
    // so koin-android ships core + Android rules together for Android consumers.
    filter {
        include("org.koin.android.**")
        include("org.koin.androidx.**")
        include("org.koin.core.**")
        include("org.koin.dsl.**")
        include("org.koin.ext.**")
        include("org.koin.mp.**")
    }
}

apply(from = file("../../gradle/publish-android.gradle.kts"))
