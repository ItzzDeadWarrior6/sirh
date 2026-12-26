plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "app.soniq.player"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.soniq.player"
        minSdk = 26
        targetSdk = 35
        buildConfigField("String", "PAYMENTS_URL", "\"${System.getenv("PAYMENTS_URL")?.takeIf { it.isNotBlank() } ?: "https://soniq.vampiremart.store/api"}\"")
        buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"${System.getenv("SPOTIFY_CLIENT_ID") ?: ""}\"")
        buildConfigField("String", "SPOTIFY_REDIRECT", "\"https://itzzdeadwarrior6.github.io/sirh/callback.html\"")
        versionCode = 4
        versionName = "0.4"
    }
    buildFeatures { compose = true; buildConfig = true }
    flavorDimensions += "mode"
    productFlavors {
        create("demo") {
            dimension = "mode"
            applicationIdSuffix = ".demo"
            manifestPlaceholders["label"] = "SONIQ Demo"
            manifestPlaceholders["scheme"] = "soniqdemo"
            buildConfigField("boolean", "DEMO", "true")
            buildConfigField("String", "SERVER_URL", "\"\"")
        }
        create("real") {
            dimension = "mode"
            manifestPlaceholders["label"] = "SONIQ"
            manifestPlaceholders["scheme"] = "soniq"
            buildConfigField("boolean", "DEMO", "false")
            buildConfigField("String", "SERVER_URL", "\"https://soniq.vampiremart.store/api\"")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
}
