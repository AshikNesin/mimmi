// APP-owned: your app's build file. Shared config comes from the groot.* convention plugins.
import java.util.Properties

plugins {
    alias(libs.plugins.groot.android.application)
    alias(libs.plugins.groot.compose)
    alias(libs.plugins.groot.test)
    alias(libs.plugins.roborazzi)
}

// Versions live in version.properties, never in this file (AGENTS.md).
val versionProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}

val gitCommit: String = providers.exec {
    commandLine("git", "rev-parse", "--short", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim().ifEmpty { "unknown" } }.getOrElse("unknown")

android {
    // The Kotlin namespace stays fixed; groot:setup changes only applicationId.
    namespace = "groot.mobile"

    defaultConfig {
        applicationId = "io.nesin.mimmi"
        versionName = versionProps.getProperty("VERSION_NAME")
        versionCode = versionProps.getProperty("VERSION_CODE").toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GIT_COMMIT", "\"$gitCommit\"")
    }

    buildFeatures {
        buildConfig = true
    }

    // The packed photo vectors both apps are tested against.
    sourceSets.getByName("androidTest").assets.srcDir("../../../spec/vectors/packed")
}

roborazzi {
    outputDir.set(file("build/outputs/roborazzi"))
}

// The screenshot tests need Robolectric's native graphics, which not every machine can load.
// They run only when recording (`pnpm screenshots`), not in a plain testDebugUnitTest.
tasks.withType<Test>().configureEach {
    if (gradle.startParameter.taskNames.none { it.contains("Roborazzi") }) {
        exclude("**/*ScreenshotsTest*")
    }
}

dependencies {
    implementation(project(":kit"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.okhttp)
    implementation(libs.tink.android)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.biometric)
    implementation(libs.commonmark)
    implementation(libs.commonmark.strikethrough)
    implementation(libs.commonmark.tasklist)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)

    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
}
