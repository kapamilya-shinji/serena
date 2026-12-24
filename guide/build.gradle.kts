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

android {
    namespace = "com.kapamilya.serena.guide"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kapamilya.serena.guide"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        // The recognition models are only useful on 64-bit phones.
        ndk { abiFilters += "arm64-v8a" }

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
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.activity:activity-ktx:1.14.0-alpha03")
}
