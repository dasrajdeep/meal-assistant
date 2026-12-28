import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

fun escapeBuildConfigString(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

val cloudConfigText = providers.fileContents(
    rootProject.layout.projectDirectory.file("cloud_config.json")
).asText.orNull

val cloudConfig: Map<String, Any?> = if (!cloudConfigText.isNullOrBlank()) {
    @Suppress("UNCHECKED_CAST")
    JsonSlurper().parseText(cloudConfigText) as? Map<String, Any?> ?: emptyMap()
} else {
    emptyMap()
}

// Cloud configuration loaded from gitignored cloud_config.json (with env var fallback)
val googleWebClientId = (cloudConfig["google_client_id"] as? String)
    ?.trim()
    ?.ifEmpty { null }
    ?: providers.environmentVariable("GOOGLE_CLIENT_ID").orNull?.trim().orEmpty()
val gcpProjectId = (cloudConfig["gcp_project_id"] as? String)
    ?.trim()
    ?.ifEmpty { null }
    ?: providers.environmentVariable("GCP_PROJECT_ID").orNull?.trim().orEmpty()

android {
    namespace = "com.fiber.mymeals"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.fiber.mymeals"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "GOOGLE_CLIENT_ID", "\"${escapeBuildConfigString(googleWebClientId)}\"")
        buildConfigField("String", "GCP_PROJECT_ID", "\"${escapeBuildConfigString(gcpProjectId)}\"")
        buildConfigField("String", "BACKEND_BASE_URL", "\"http://10.0.0.5:8001\"")
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // OkHttp & Serialization
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)

    // Google Auth
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
    implementation(libs.play.services.auth)

    // Image loading
    implementation(libs.coil.compose)

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
