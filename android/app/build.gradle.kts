import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun readSecretProp(key: String): String {
    val raw = localProps.getProperty(key)
        ?: (project.findProperty(key) as? String)
        ?: System.getenv(key)
        ?: ""
    return raw.replace("\\", "\\\\").replace("\"", "\\\"")
}

android {
    namespace = "com.nocapocket.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nocapocket.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "1.5.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        // Provider API keys & endpoints read safely from local.properties / env at build time
        buildConfigField("String", "NOCA_CLOUD_ENDPOINT", "\"${readSecretProp("NOCA_CLOUD_ENDPOINT")}\"")
        buildConfigField("String", "NVIDIA_API_KEY", "\"${readSecretProp("NVIDIA_API_KEY")}\"")
        buildConfigField("String", "GEMINI_API_KEY", "\"${readSecretProp("GEMINI_API_KEY")}\"")
        buildConfigField("String", "OPENAI_API_KEY", "\"${readSecretProp("OPENAI_API_KEY")}\"")
        buildConfigField("String", "OPENROUTER_API_KEY", "\"${readSecretProp("OPENROUTER_API_KEY")}\"")
        buildConfigField("String", "ANTHROPIC_API_KEY", "\"${readSecretProp("ANTHROPIC_API_KEY")}\"")
        buildConfigField("String", "CUSTOM_OPENAI_BASE_URL", "\"${readSecretProp("CUSTOM_OPENAI_BASE_URL")}\"")
        buildConfigField("String", "CUSTOM_OPENAI_API_KEY", "\"${readSecretProp("CUSTOM_OPENAI_API_KEY")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            applicationIdSuffix = ".debug"
            isDebuggable = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
