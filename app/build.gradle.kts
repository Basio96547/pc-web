plugins {
    id("com.android.application") // AGP 9: Kotlin is built in
}

android {
    namespace = "com.basil.pcweb"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.basil.pcweb"
        minSdk = 29 // Android 10+: MediaStore downloads without a storage permission
        targetSdk = 36
        val vc = (project.findProperty("vc") as String?)?.toIntOrNull() ?: 1
        versionCode = vc
        versionName = "1.0.$vc"
    }
    signingConfigs {
        // fixed debug-only key (not a secret) so every new build installs over the previous one
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android"
            enableV1Signing = true; enableV2Signing = true; enableV3Signing = true
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}

dependencies {
    implementation("androidx.webkit:webkit:1.18.0")
}
