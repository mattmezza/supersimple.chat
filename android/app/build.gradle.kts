import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "chat.supersimple.app"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "chat.supersimple.app"
        minSdk = 26
        targetSdk { version = release(37) }
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.JVM_17 }
}

dependencies {
    implementation(project(":videocalls"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.browser:browser:1.9.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.work:work-runtime-ktx:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    implementation("io.coil-kt.coil3:coil-compose:3.4.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.4.0")
    implementation("org.unifiedpush.android:connector:3.3.5")
    if (providers.gradleProperty("sscEmbeddedFcm").orElse("true").get().toBoolean()) {
        implementation("org.unifiedpush.android:embedded-fcm-distributor:3.1.0")
    }

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

abstract class ChatAssets : DefaultTask() {
    @get:InputFile abstract val emoji: RegularFileProperty
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun copy() {
        val target = outputDirectory.file("emoji-catalog.json").get().asFile
        target.parentFile.mkdirs()
        emoji.get().asFile.copyTo(target, overwrite = true)
    }
}

androidComponents.onVariants { variant ->
    val assets = tasks.register<ChatAssets>("copy${variant.name.replaceFirstChar(Char::uppercase)}ChatAssets") {
        emoji.set(rootProject.layout.projectDirectory.file("../pwa/public/emoji-catalog.json"))
        outputDirectory.set(layout.buildDirectory.dir("generated/chat-assets/${variant.name}"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(assets, ChatAssets::outputDirectory)
}
