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
        versionCode = 2
        versionName = "0.2"
    }
    buildFeatures { compose = true; buildConfig = true }
    flavorDimensions += "mode"
    productFlavors {
        create("demo") {
            dimension = "mode"
            applicationIdSuffix = ".demo"
            manifestPlaceholders["label"] = "SONIQ Demo"
            buildConfigField("boolean", "DEMO", "true")
            buildConfigField("String", "SERVER_URL", "\"\"")
        }
        create("real") {
            dimension = "mode"
            manifestPlaceholders["label"] = "SONIQ"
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
