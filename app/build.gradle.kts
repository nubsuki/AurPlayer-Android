plugins {
    id("com.android.application")
}

// The release workflow sets the version.
val appVersion = providers.gradleProperty("appVersion").getOrElse("1.0.0")

android {
    namespace = "dev.nubsuki.aurplayer"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.nubsuki.aurplayer"
        // Android 11
        minSdk = 30
        targetSdk = 37
        // Android needs a number that grows: 1.2.3 becomes 1002003.
        versionCode = appVersion.split(".").fold(0) { code, part -> code * 1000 + part.toInt() }
        versionName = appVersion
    }

    buildTypes {
        release {
            // Leaves out the parts of the libraries that the app does not use.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

dependencies {
    // Runs plugins before the page loads.
    implementation("androidx.webkit:webkit:1.18.0")
    // Listen Along's connection to the server.
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    // The Library's player.
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-session:1.11.2")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.2")

    testImplementation("junit:junit:4.13.2")
    // Android's JSON classes do not work in tests.
    testImplementation("org.json:json:20250517")
}
