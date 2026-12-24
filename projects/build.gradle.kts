plugins {
    //trick: for the same plugin versions in all sub-modules
    alias(libs.plugins.kotlinMultiplatform).apply(false)
    alias(libs.plugins.androidLibrary).apply(false)
    alias(libs.plugins.androidApplication).apply(false)
    alias(libs.plugins.androidTest).apply(false)
    alias(libs.plugins.androidxBaselineprofile).apply(false)
    alias(libs.plugins.kotlinAndroid).apply(false)
    alias(libs.plugins.dokka).apply(false)
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.kotlinBinary)
//    alias(libs.plugins.nexusPublish)
    alias(libs.plugins.nmcp)
}

fun getRepositoryUsername(): String =
    findProperty("OSSRH_USERNAME")?.toString() ?: System.getenv("OSSRH_USERNAME") ?: ""

fun getRepositoryPassword(): String =
    findProperty("OSSRH_PASSWORD")?.toString() ?: System.getenv("OSSRH_PASSWORD") ?: ""

//nexusPublishing {
//    repositories {
//        sonatype {
//            nexusUrl.set(uri("https://s01.oss.sonatype.org/service/local/"))
//            username.set(getRepositoryUsername())
//            password.set(getRepositoryPassword())
//        }
//    }
//}

nmcpAggregation {
    centralPortal {
        username.set(getRepositoryUsername())
        password.set(getRepositoryPassword())
        // publish manually from the portal
        publishingType = "USER_MANAGED"
    }

    // Publish all projects that apply the 'maven-publish' plugin
    publishAllProjectsProbablyBreakingProjectIsolation()

}

apiValidation {
    ignoredProjects += setOf("baselineprofile", "baselineprofile-app")
}

allprojects {

    val koinVersion: String by project

    group = "io.insert-koin"
    version = koinVersion

    if (name != "baselineprofile" && name != "baselineprofile-app") {
        apply(plugin = "org.jetbrains.dokka")
        val javadocJar: TaskProvider<Jar> by tasks.registering(Jar::class) {
            dependsOn("dokkaGeneratePublicationHtml")
            archiveClassifier.set("javadoc")
            from(layout.buildDirectory.dir("dokka/html"))
        }
    }
}