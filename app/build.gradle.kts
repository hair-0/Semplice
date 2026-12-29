plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
    id("androidx.room")
}

val packageSeparateAbis = providers.gradleProperty("sempliceAbiApks").map { it.toBoolean() }.orElse(false)

val playerVersion = "1.0.3-alpha"

android {
    namespace = "app.semplice.player"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.semplice.player"
        minSdk = 29
        targetSdk = 36
        // Keep Android's install counter increasing independently of the displayed version.
        versionCode = 25
        versionName = playerVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    androidResources {
        noCompress += "xz"
        // Match locales_config.xml. This filters dependency UI strings, not fonts or song languages.
        localeFilters += listOf("en", "zh-rCN")
    }
    // Compress bytecode for direct APK downloads. Keep native code page-aligned and directly mappable.
    packaging.dex.useLegacyPackaging = true
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets.getByName("androidTest").assets.directories.add("schemas")
    sourceSets.getByName("main") {
        listOf("core/design", "core/lyrics", "core/playback", "core/library", "extension-api", "extension-host").forEach {
            kotlin.directories.add(rootProject.file("$it/src/main/java").path)
        }
        kotlin.directories.add(rootProject.file("extension-host/src/local/java").path)
    }
    splits {
        abi {
            isEnable = packageSeparateAbis.get()
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            isUniversalApk = true
        }
    }
}

room { schemaDirectory("$projectDir/schemas") }

// Wildcard domains in the signed manifests use OkHttp's public suffix list.
// Local JVM tests need the classpath resource instead of Android's AssetManager.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "com.squareup.okhttp3" && requested.name == "okhttp") {
            useTarget("com.squareup.okhttp3:okhttp-jvm:${requested.version}")
        }
    }
}

dependencies {
    implementation("io.github.dokar3:quickjs-kt:1.1.3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.compose.foundation:foundation:1.12.0")
    implementation("androidx.compose.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    implementation("androidx.paging:paging-compose:3.5.3")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-paging:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("io.github.kyant0:backdrop:2.0.1")
    implementation("io.github.kyant0:taglib:1.0.6")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.3.0")
    implementation("org.tukaani:xz:1.10")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.12.0")
    androidTestImplementation("androidx.work:work-testing:2.12.0")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver3:5.3.0")
    androidTestImplementation("com.squareup.okhttp3:okhttp-tls:5.3.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.12.0")
}
