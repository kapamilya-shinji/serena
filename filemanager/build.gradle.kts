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
    namespace = "com.kapamilya.serena.filemanager"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kapamilya.serena.filemanager"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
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

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // The screen tests run Android's own code on the computer, which reaches into these parts of Java.
        unitTests.all { test ->
            test.jvmArgs(listOf("java.io", "java.lang", "java.lang.reflect", "java.net", "java.nio", "java.util", "sun.nio.ch", "jdk.internal.access")
                .map { "--add-opens=java.base/$it=ALL-UNNAMED" })
            test.maxHeapSize = "2g"
        }
    }
}

// The app itself uses no library at all, only Android and Kotlin: small, quick to start, little that can break.
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
}
