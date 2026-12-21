plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The release workflow passes the version of the GitHub release: -PversionName=1.2.0 -PversionCode=<run number>
val appVersionName = (project.findProperty("versionName") as String?) ?: "1.0.0"
val appVersionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.sonarix.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.sonarix.app"
        minSdk = 26
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
    }

    // One fixed key for every build, so an in-app update always installs over the previous version.
    // (Fork the project? Make your own key:  keytool -genkeypair -keystore app/sonarix.keystore -alias sonarix -keyalg RSA -keysize 2048 -validity 36500)
    signingConfigs {
        create("sonarix") {
            storeFile = file("sonarix.keystore")
            storePassword = "sonarix"
            keyAlias = "sonarix"
            keyPassword = "sonarix"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("sonarix") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("sonarix")
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
