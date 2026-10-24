plugins {
    id("com.android.application")
}

android {
    namespace = "com.shinji.serena.mail"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kapamilya.serena.mail"
        minSdk = 26
        targetSdk = 36
        versionCode = 12
        versionName = "5.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "DEVELOPER_NAME", "\"Shinji\"")
        buildConfigField("String", "DEVELOPER_EMAIL", "\"shinjisakiyama@gmail.com\"")
        buildConfigField("String", "COPYRIGHT_NOTICE", "\"Copyright © 2026 Shinji. All Rights Reserved. Bayanihan • Magna Carta • Kapamilya\"")
        buildConfigField("String", "AI_ENGINE_ATTRIBUTION", "\"Gemma 4 (Developed by Google DeepMind)\"")
        buildConfigField("String", "GITLAB_PROJECT_URL", "\"https://gitlab.com/kapamilya/serena\"")
        buildConfigField("String", "REPO_RELEASE_TAG", "\"v5.0.0\"")

    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("app/serena-release-key.jks")
            storePassword = "serena2026"
            keyAlias = "serena_key"
            keyPassword = "serena2026"
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
            enableV4Signing = true
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/{NOTICE.md,LICENSE.md,NOTICE,LICENSE}"
        }
    }
}

dependencies {
    // AndroidX Core & UI Bleeding-Edge
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")
    implementation("androidx.activity:activity-ktx:1.14.0-alpha03")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0")
    implementation("androidx.security:security-crypto:1.1.0")

    // Coroutines Latest
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // Google Sign-In & Google Auth (Play Services Latest)
    implementation("com.google.android.gms:play-services-auth:21.3.0")

    // JavaMail API for Android (IMAP / SMTP for Gmail)
    implementation("com.sun.mail:android-mail:1.6.7")
    implementation("com.sun.mail:android-activation:1.6.7")

    // Google AI Edge / Gemma 4 / LiteRT 2.3.0 / AICore / ML Kit GenAI Early-Access Beta
    implementation("com.google.mediapipe:tasks-genai:0.10.35")
    implementation("com.google.ai.edge.aicore:aicore:0.0.1-exp02")
    implementation("com.google.mlkit:genai-summarization:1.0.0-beta1")
    implementation("com.google.mlkit:genai-rewriting:1.0.0-beta1")
    implementation("com.google.mlkit:genai-proofreading:1.0.0-beta1")

    // Unit Testing
    testImplementation("junit:junit:4.13.2")
}
