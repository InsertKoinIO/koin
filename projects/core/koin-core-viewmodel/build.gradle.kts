import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinMultiplatform)
}

val koinVersion: String by project
version = koinVersion

kotlin {
    androidTarget {
        publishLibraryVariants("release")
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_1_8)
        }
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

//    // Enable context receivers for all targets
//    targets.all {
//        compilations.all {
//            kotlinOptions {
//                freeCompilerArgs += listOf("-Xcontext-receivers")
//            }
//        }
//    }

    js(IR) {
        nodejs()
        browser()
        binaries.executable()
    }

    wasmJs {
        binaries.executable()
        nodejs()
    }

    iosX64()
    iosArm64()
    iosSimulatorArm64()
    macosX64()
    macosArm64()
    tvosArm64()
    tvosSimulatorArm64()
    tvosX64()
    watchosArm64()
    watchosDeviceArm64()
    watchosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":core:koin-core"))
            api(libs.androidx.lifecycleViewmodel)
            api(libs.androidx.lifecycleViewmodelSavedState)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.test.junit)
        }
    }
}

// Not dependencies: a constraint only applies when a consumer already has the JetBrains artifact in its graph,
// so watchosDeviceArm64 (absent from org.jetbrains.androidx.lifecycle) still resolves.
// It lifts older JetBrains forks (real JS and Wasm klibs before 2.9.2) to the version that redirects to androidx.lifecycle,
// as the former org.jetbrains.androidx.lifecycle dependency did.
dependencies {
    constraints {
        add("commonMainApi", libs.jb.lifecycleViewmodel) {
            because("Aligns older JetBrains lifecycle forks with androidx.lifecycle, see androidx-lifecycle-kmp")
        }
        add("commonMainApi", libs.jb.lifecycleViewmodelSavedState) {
            because("Aligns older JetBrains lifecycle forks with androidx.lifecycle, see androidx-lifecycle-kmp")
        }
    }
}

val verifyJbLifecycleConstraints by tasks.registering {
    group = "verification"
    description = "Checks that the published JS and Wasm metadata constrain org.jetbrains.androidx.lifecycle to jb-lifecycle"
    val expected = libs.versions.jb.lifecycle.get()
    val moduleFiles = listOf("js", "wasmJs").map { layout.buildDirectory.file("publications/$it/module.json") }
    dependsOn("generateMetadataFileForJsPublication", "generateMetadataFileForWasmJsPublication")
    inputs.files(moduleFiles)
    val marker = layout.buildDirectory.file("verifyJbLifecycleConstraints/ok")
    outputs.file(marker)
    doLast {
        val wanted = listOf("lifecycle-viewmodel", "lifecycle-viewmodel-savedstate")
        moduleFiles.forEach { file ->
            @Suppress("UNCHECKED_CAST")
            val json = groovy.json.JsonSlurper().parse(file.get().asFile) as Map<String, Any>
            val variants = (json["variants"] as List<Map<String, Any>>).filter { (it["name"] as String).endsWith("ApiElements-published") }
            check(variants.isNotEmpty()) { "No ApiElements variant in ${file.get().asFile}" }
            variants.forEach { variant ->
                val constraints = variant["dependencyConstraints"] as? List<Map<String, Any>> ?: emptyList()
                wanted.forEach { module ->
                    val found = constraints.firstOrNull { it["group"] == "org.jetbrains.androidx.lifecycle" && it["module"] == module }
                    val requires = ((found?.get("version") as? Map<*, *>)?.get("requires"))
                    check(requires == expected) {
                        "${file.get().asFile.parentFile.name}/${variant["name"]}: expected a constraint on org.jetbrains.androidx.lifecycle:$module:$expected, got $requires"
                    }
                }
            }
        }
        marker.get().asFile.apply { parentFile.mkdirs(); writeText("ok") }
    }
}
tasks.matching { it.name == "jvmTest" || it.name == "check" }.configureEach { dependsOn(verifyJbLifecycleConstraints) }

val androidCompileSDK : String by project
val androidMinSDK : String by project

android {
    namespace = "org.koin.viewmodel"
    compileSdk = androidCompileSDK.toInt()
    defaultConfig {
        minSdk = androidMinSDK.toInt()
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

apply(from = file("../../gradle/publish.gradle.kts"))
