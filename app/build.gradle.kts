import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.protobuf)
}

// CI sets NOOK_VERSION_CODE (run number + 100); local builds default to 1.
val nookVersionCode = System.getenv("NOOK_VERSION_CODE")?.toIntOrNull() ?: 1

android {
    namespace = "app.nook"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.nook"
        minSdk = 29
        targetSdk = 36
        versionCode = nookVersionCode
        versionName = "0.2.$nookVersionCode"

        buildConfigField("String", "UPDATE_OWNER", "\"aviato28\"")
        buildConfigField("String", "UPDATE_REPO", "\"sim1\"")
    }

    // Release signing comes only from the environment; no fallback to debug signing.
    val keystorePath = System.getenv("NOOK_KEYSTORE_FILE")
    val releaseSigning = if (!keystorePath.isNullOrBlank()) {
        signingConfigs.create("release") {
            storeFile = file(keystorePath)
            storePassword = System.getenv("NOOK_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("NOOK_KEY_ALIAS")
            keyPassword = System.getenv("NOOK_KEY_PASSWORD")
        }
    } else {
        null
    }

    buildTypes {
        debug {
            applicationIdSuffix = ""
            buildConfigField("boolean", "DEBUG_TOOLS", "true")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            buildConfigField("boolean", "DEBUG_TOOLS", "false")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = releaseSigning
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        warningsAsErrors = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// An unsigned release APK is useless for updates; fail loudly instead.
val requireReleaseSigning = tasks.register("requireReleaseSigning") {
    val hasKeystore = !System.getenv("NOOK_KEYSTORE_FILE").isNullOrBlank()
    doFirst {
        if (!hasKeystore) {
            throw GradleException(
                "Release builds must be signed: set NOOK_KEYSTORE_FILE, NOOK_KEYSTORE_PASSWORD, " +
                    "NOOK_KEY_ALIAS and NOOK_KEY_PASSWORD.",
            )
        }
    }
}
tasks.matching { it.name == "packageRelease" }.configureEach { dependsOn(requireReleaseSigning) }

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.glance.appwidget)
    implementation(libs.okhttp)
    implementation(libs.dadb)
    implementation(libs.protobuf.javalite)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// Screenshots land in build/outputs/roborazzi (recordRoborazziDebug). Plain testDebugUnitTest never
// records or compares, so CI needs no baselines.
roborazzi {
    outputDir.set(layout.buildDirectory.dir("outputs/roborazzi"))
}

// Lite protobuf for the Google TV remote protocol. Sources live in src/main/proto.
protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:${libs.versions.protobuf.get()}"
    }
    generateProtoTasks {
        all().forEach { task ->
            task.builtins {
                create("java") { option("lite") }
            }
        }
    }
}
