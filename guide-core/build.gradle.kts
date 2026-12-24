// The part of Serena Guide without a screen: seeing, directions, words and voice. Used by :guide, and by :app later.
plugins {
    id("com.android.library")
}

android {
    namespace = "com.kapamilya.serena.guide.core"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

// The other modules switch this check off (their alpha libraries ask for a newer compileSdk). In a library its output
// folder is still needed, so here only the check itself is left out.
tasks.matching { it.name.startsWith("check") && it.name.endsWith("AarMetadata") }.configureEach {
    actions.clear()
    doLast { outputs.files.forEach { it.mkdirs() } }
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
    // ONNX Runtime's Java API (MIT), fetched by scripts/fetch_ort_java.sh. The app that uses this library brings
    // the jar and its native runtime itself, so :app keeps the single copy it already has.
    compileOnly(files("${rootDir}/third_party/ort-java/onnxruntime-android-1.28.0-classes.jar"))

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.annotation:annotation-experimental:1.5.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.12.0-alpha05")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.12.0-alpha05")
    implementation("androidx.camera:camera-core:1.7.0-alpha03")
    implementation("androidx.camera:camera-camera2:1.7.0-alpha03")
    implementation("androidx.camera:camera-lifecycle:1.7.0-alpha03")

    testImplementation("junit:junit:4.13.2")
}
