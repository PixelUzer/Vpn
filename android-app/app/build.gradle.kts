import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "ru.ruflow.v2raytun"
    compileSdk = 36

    defaultConfig {
        applicationId = "ru.ruflow.v2raytun"
        minSdk = 26
        targetSdk = 36
        versionCode = (project.findProperty("ruflowVersionCode") as String?)?.toIntOrNull() ?: 162
        versionName = (project.findProperty("ruflowVersionName") as String?)
            ?.takeIf { it.isNotBlank() }
            ?: "2.2.0"

        val githubRepo = ((project.findProperty("ruflowGithubRepo") as String?)
            ?.takeIf { it.isNotBlank() }
            ?: "PixelUzer/ekstremistov-net-vpn")
            .trim()
            .replace("\"", "")
        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("release") {
            val storeFileProp = (project.findProperty("ruflowStoreFile") as String?)
                ?.takeIf { it.isNotBlank() }
                ?: System.getenv("RUFLOW_STORE_FILE")?.takeIf { it.isNotBlank() }
            if (!storeFileProp.isNullOrBlank()) {
                storeFile = File(storeFileProp)
                storeType = "PKCS12"
                storePassword = (project.findProperty("ruflowStorePassword") as String?)
                    ?.takeIf { it.isNotBlank() }
                    ?: System.getenv("RUFLOW_STORE_PASSWORD")
                    ?: ""
                keyAlias = (project.findProperty("ruflowKeyAlias") as String?)
                    ?.takeIf { it.isNotBlank() }
                    ?: System.getenv("RUFLOW_KEY_ALIAS")
                    ?: "ruflow"
                keyPassword = (project.findProperty("ruflowKeyPassword") as String?)
                    ?.takeIf { it.isNotBlank() }
                    ?: System.getenv("RUFLOW_KEY_PASSWORD")
                    ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            val releaseSigning = signingConfigs.getByName("release")
            signingConfig = if (releaseSigning.storeFile != null && releaseSigning.storeFile!!.exists()) {
                releaseSigning
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            // Keep identical package name & clean version name without "-debug" suffix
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

    packaging {
        jniLibs {
            // Required for Android 15/16 16 KB ELF page alignment (libxray.so / libv2ray.so)
            useLegacyPackaging = false
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // Optional drop-in Xray core AAR (place libv2ray.aar into app/libs/ if desired)
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.1")

    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
