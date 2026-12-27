plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// CI signs every build with the same key (repo secrets), so a new APK installs over the old one
val keystoreFile = System.getenv("BGSN_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }

android {
    namespace = "com.bgsn.stream"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bgsn.stream"
        minSdk = 29
        targetSdk = 35
        // +10 keeps GitHub builds above the test builds already handed out (up to 48)
        val build = (System.getenv("GITHUB_RUN_NUMBER") ?: "-9").toInt() + 10
        versionCode = build
        versionName = "1.0.$build"
    }

    signingConfigs {
        if (keystoreFile != null) {
            create("release") {
                storeFile = keystoreFile
                storePassword = System.getenv("BGSN_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("BGSN_KEY_ALIAS")
                keyPassword = System.getenv("BGSN_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (keystoreFile != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation("com.github.pedroSG94.RootEncoder:library:2.8.2")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("com.google.android.gms:play-services-auth:21.4.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
