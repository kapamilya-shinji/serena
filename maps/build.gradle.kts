import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
}

val localProps = Properties().apply {
    val propFile = rootProject.file("local.properties")
    if (propFile.exists()) {
        propFile.inputStream().use { load(it) }
    }
}

// Kapamilya Serena Maps uses the Android framework and the Kotlin standard library. Only the screen that looks for traffic
// lights with the camera brings in :guide-core (the eyes of Serena Guide) and ONNX Runtime, set up as in guide/build.gradle.kts.
// No API key, no paid service, no sign-up. See maps/README.md for the map services it talks to.
android {
    namespace = "com.kapamilya.serena.maps"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kapamilya.serena.maps"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        // Fixed key for test builds only (not the release key). It is public on purpose, so test
        // builds from CI install over each other. Never sign a real release with it.
        create("serenaTest") {
            storeFile = rootProject.file("testkey/serena-test-debug.keystore")
            storePassword = "android"
            keyAlias = "serena_test"
            keyPassword = "android"
        }
        create("release") {
            val keystorePath = localProps.getProperty("SERENA_STORE_FILE")
                ?: System.getenv("SERENA_STORE_FILE")
                ?: "serena-release-key.jks"
            // An absolute path (CI puts the key in a temp folder) is used as is; a bare name is looked up in app/.
            storeFile = if (File(keystorePath).isAbsolute) File(keystorePath) else rootProject.file("app/$keystorePath")
            storePassword = localProps.getProperty("SERENA_STORE_PASSWORD")
                ?: System.getenv("SERENA_STORE_PASSWORD")
                ?: ""
            keyAlias = localProps.getProperty("SERENA_KEY_ALIAS")
                ?: System.getenv("SERENA_KEY_ALIAS")
                ?: ""
            keyPassword = localProps.getProperty("SERENA_KEY_PASSWORD")
                ?: System.getenv("SERENA_KEY_PASSWORD")
                ?: ""
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
            enableV4Signing = true
        }
    }

    buildTypes {
        release {
            val releaseSign = signingConfigs.getByName("release")
            if (releaseSign.storeFile?.exists() == true && !releaseSign.storePassword.isNullOrEmpty()) {
                signingConfig = releaseSign
            }
            isMinifyEnabled = false
        }
        debug {
            val releaseSign = signingConfigs.getByName("release")
            signingConfig = if (releaseSign.storeFile?.exists() == true && !releaseSign.storePassword.isNullOrEmpty()) {
                releaseSign
            } else {
                signingConfigs.getByName("serenaTest")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }

    // ONNX Runtime's native part, fetched by scripts/fetch_ort_java.sh (the same files :app uses).
    sourceSets["main"].jniLibs.srcDir("${rootDir}/third_party/ort-java-jni")

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += "**/*.so"
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/INDEX.LIST"
            excludes += "/META-INF/DEPENDENCIES"
            pickFirsts += "META-INF/**"
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        abortOnError = false
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

tasks.matching { it.name.endsWith("AarMetadata") }.configureEach {
    enabled = false
}

configurations.all {
    resolutionStrategy {
        force(
            "org.jetbrains.kotlin:kotlin-stdlib:2.5.0-Beta2",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.5.0-Beta2",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.5.0-Beta2",
            "org.jetbrains.kotlin:kotlin-stdlib-common:2.5.0-Beta2"
        )
    }
}

dependencies {
    implementation(project(":guide-core"))
    implementation(files("${rootDir}/third_party/ort-java/onnxruntime-android-1.28.0-classes.jar"))
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-ktx:1.14.0-alpha03")
    testImplementation("junit:junit:4.13.2")
    // The real org.json; the copy in the Android stub jar only throws in unit tests.
    testImplementation("org.json:json:20250517")
    // Runs the real screens and the guidance service on the computer.
    testImplementation("org.robolectric:robolectric:4.18.1")
}
