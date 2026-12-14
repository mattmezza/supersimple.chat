import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseVersion = providers.gradleProperty("sscAndroidVersion").orNull
val releaseVersionCode = releaseVersion?.let { version ->
    require(version.matches(Regex("(0|[1-9][0-9]{0,3})\\.(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})"))) {
        "Use an Android release version with major.minor.patch and no leading zeros."
    }
    val (major, minor, patch) = version.split('.').map(String::toInt)
    require(major <= 2099) { "Android release major versions can range from 0 to 2099." }
    major * 1_000_000 + minor * 1_000 + patch + 1
}

android {
    namespace = "chat.supersimple.app"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "chat.supersimple.app"
        minSdk = 26
        targetSdk { version = release(37) }
        versionCode = releaseVersionCode ?: 1
        versionName = releaseVersion ?: "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (releaseVersion != null) {
        val signing = signingConfigs.create("release") {
            storeFile = file(providers.environmentVariable("SSC_ANDROID_KEYSTORE").get())
            storePassword = providers.environmentVariable("SSC_ANDROID_KEYSTORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("SSC_ANDROID_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("SSC_ANDROID_KEY_PASSWORD").get()
        }
        buildTypes.named("release") { signingConfig = signing }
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
    implementation("androidx.media3:media3-muxer:1.9.0")
    implementation("androidx.work:work-runtime-ktx:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    implementation("io.coil-kt.coil3:coil-compose:3.4.0")
    implementation("io.coil-kt.coil3:coil-gif:3.4.0")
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
    @get:InputFile abstract val releaseNotes: RegularFileProperty
    @get:Input abstract val appVersion: Property<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun copy() {
        val target = outputDirectory.file("emoji-catalog.json").get().asFile
        target.parentFile.mkdirs()
        emoji.get().asFile.copyTo(target, overwrite = true)

        val releases = JsonSlurper().parse(releaseNotes.get().asFile) as Map<*, *>
        val currentVersion = releaseVersion(appVersion.get())
        val compareVersion = compareBy<List<Int>>({ it[0] }, { it[1] }, { it[2] })
        val release = releases.entries.mapNotNull { (key, value) ->
            val tag = (key as? String)?.takeIf { it.startsWith("android-v") } ?: return@mapNotNull null
            val notes = value as? Map<*, *> ?: return@mapNotNull null
            val version = releaseVersion(tag.removePrefix("android-v")) ?: return@mapNotNull null
            if (currentVersion == null || compareVersion.compare(version, currentVersion) > 0) return@mapNotNull null
            version to (notes + ("version" to tag))
        }.maxWithOrNull { first, second -> compareVersion.compare(first.first, second.first) }
        outputDirectory.file("release-notes.json").get().asFile.writeText(JsonOutput.toJson(release?.second.orEmpty()))
    }

    private fun releaseVersion(version: String): List<Int>? {
        if (!version.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+"))) return null
        val parts = version.split('.').mapNotNull(String::toIntOrNull)
        return parts.takeIf { it.size == 3 }
    }
}

androidComponents.onVariants { variant ->
    val assets = tasks.register<ChatAssets>("copy${variant.name.replaceFirstChar(Char::uppercase)}ChatAssets") {
        emoji.set(rootProject.layout.projectDirectory.file("../pwa/public/emoji-catalog.json"))
        releaseNotes.set(rootProject.layout.projectDirectory.file("../pwa/src/release-notes.json"))
        appVersion.set(variant.outputs.single().versionName)
        outputDirectory.set(layout.buildDirectory.dir("generated/chat-assets/${variant.name}"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(assets, ChatAssets::outputDirectory)
}
