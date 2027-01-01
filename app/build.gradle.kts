import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Version number = number of commits, so every push is a newer version (the in-app update check compares these).
val gitCount: Int = try {
    providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }.standardOutput.asText.get().trim().toInt()
} catch (e: Exception) { 1 }

// Release signing key: keystore.properties next to the root build file (never committed), or RELEASE_* environment variables on GitHub.
val keyProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signProp(name: String, env: String): String? = keyProps.getProperty(name) ?: System.getenv(env)


android {
    namespace = "com.mymovieapp.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mymovieapp.app"
        minSdk = 26
        targetSdk = 35
        versionCode = gitCount
        versionName = "1.0.$gitCount"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }   // LibVLC is big: keep only the phone/TV CPUs
    }

    signingConfigs {
        val storePath = signProp("storeFile", "RELEASE_STORE_FILE")
        if (storePath != null && file(storePath).exists()) {
            create("release") {
                storeFile = file(storePath)
                storePassword = signProp("storePassword", "RELEASE_STORE_PASSWORD")
                keyAlias = signProp("keyAlias", "RELEASE_KEY_ALIAS") ?: "mymovieapp"
                keyPassword = signProp("keyPassword", "RELEASE_KEY_PASSWORD")
            }
        }
    }


    buildTypes {
        release {
            // Not debuggable (fast). Signed with the release key (keystore.properties locally, secrets on GitHub); falls back to the debug key if neither exists.
            // Code shrinking is off: it broke the PC share (SMB) library, which loads classes by reflection.
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/versions/**",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/INDEX.LIST",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1"
            )
        }
    }
}

// Room KSP Schema location config
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.09.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3:1.5.0-alpha04")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.tvprovider:tvprovider:1.0.0")
    implementation("androidx.palette:palette-ktx:1.0.0")

    // Room
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")

    // Media3 (All versions aligned to 1.5.0)
    implementation("androidx.media3:media3-exoplayer:1.5.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.0")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.0")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.0") // Updated from 1.3.1
    implementation("androidx.media3:media3-ui:1.5.0")

    // LibVLC (VLC's own playback engine)
    implementation("org.videolan.android:libvlc-all:3.7.6") {
        exclude(group = "org.jetbrains.kotlin")   // it brings a newer Kotlin runtime than this project uses
    }

    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.hierynomus:smbj:0.13.0")
        implementation("com.rapid7.client:dcerpc:0.12.0") {
        exclude(group = "org.bouncycastle")
        exclude(group = "com.hierynomus", module = "smbj")
    }
    implementation("commons-net:commons-net:3.11.1")
    implementation("com.google.android.gms:play-services-cast-framework:21.5.0")
    implementation("androidx.mediarouter:mediarouter:1.7.0")
}