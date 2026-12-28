plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val releaseRepository = providers.gradleProperty("releaseRepository").orElse("Ianzb/NJUScheduleX_Android").get()
require(releaseRepository.isEmpty() || Regex("[a-zA-Z0-9_.-]+/[a-zA-Z0-9_.-]+").matches(releaseRepository))

val signingSecrets = listOf("KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD")
    .associateWith { providers.environmentVariable(it).orNull?.takeIf(String::isNotBlank) }
val releaseKeystore = rootProject.file("release.keystore")
val hasReleaseSigning = releaseKeystore.isFile && signingSecrets.values.all { it != null }

abstract class BundleChangelog : DefaultTask() {
    @get:InputFile abstract val source: RegularFileProperty
    @get:OutputDirectory abstract val destination: DirectoryProperty

    @TaskAction fun copyChangelog() {
        source.get().asFile.copyTo(destination.file("changelog.md").get().asFile, overwrite = true)
    }
}

val bundleChangelog = tasks.register<BundleChangelog>("bundleChangelog") {
    source.set(rootProject.layout.projectDirectory.file("changelog.md"))
    destination.set(layout.buildDirectory.dir("generated/changelog/assets"))
}

android {
    namespace = "cn.ianzb.njuschedulex"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "cn.ianzb.njuschedulex"
        minSdk = 33
        targetSdk = 37
        versionCode = 14
        versionName = "0.7.2"
        buildConfigField("String", "RELEASE_REPOSITORY", "\"$releaseRepository\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    if (hasReleaseSigning) {
        signingConfigs.create("release") {
            storeFile = releaseKeystore
            storePassword = signingSecrets.getValue("KEYSTORE_PASSWORD")
            keyAlias = signingSecrets.getValue("KEY_ALIAS")
            keyPassword = signingSecrets.getValue("KEY_PASSWORD")
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }
    buildTypes.getByName("release") {
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        ndk.abiFilters += "arm64-v8a"
    }
    packaging.dex.useLegacyPackaging = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(bundleChangelog, BundleChangelog::destination)
}

ksp { arg("room.schemaLocation", file("schemas").path) }

dependencies {
    implementation("androidx.core:core-ktx:1.20.0")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("org.commonmark:commonmark:0.33.0")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    ksp("androidx.room:room-compiler:2.8.5")
    val miuix = "0.9.5-rc06"
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:$miuix")
    implementation("top.yukonga.miuix.kmp:miuix-glass-android:$miuix")
    implementation("top.yukonga.miuix.kmp:miuix-preference-android:$miuix")
    implementation("top.yukonga.miuix.kmp:miuix-nav-android:$miuix")
    implementation("androidx.navigationevent:navigationevent-android:1.2.0")
    implementation("androidx.navigationevent:navigationevent-compose-android:1.2.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
}









