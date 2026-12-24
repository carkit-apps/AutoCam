plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.kooo.evcam"
    compileSdk = 36

    // AutoCam: signed with our own key. build.ps1 passes the keystore and its password in the environment
    // (AUTOCAM_KEYSTORE, AUTOCAM_KEYSTORE_PASSWORD, AUTOCAM_KEY_ALIAS); neither is in git. Upstream's
    // keystore/release.jks is the public AOSP test key and is not used.
    signingConfigs {
        create("release") {
            val ks = System.getenv("AUTOCAM_KEYSTORE")
            if (ks != null) {
                storeFile = file(ks)
                storePassword = System.getenv("AUTOCAM_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("AUTOCAM_KEY_ALIAS") ?: "autocam"
                keyPassword = System.getenv("AUTOCAM_KEYSTORE_PASSWORD")
            }
        }
    }

    defaultConfig {
        applicationId = "com.github.autocam"
        minSdk = 28
        targetSdk = 36
        versionCode = 13
        versionName = "1.2.7"


        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            // 使用签名配置
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    sourceSets {
        getByName("main") {
            assets.srcDir("../assets")
        }
    }

}

dependencies {
    implementation(libs.appcompat)
    implementation(libs.recyclerview)

    // Telegram (plain HTTP and JSON)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")

    // the QR code of "Copy to phone" and its small web server
    implementation("com.google.zxing:core:3.5.1")
    implementation("org.nanohttpd:nanohttpd:2.3.1")

    // the start of the background service every now and then
    implementation("androidx.work:work-runtime:2.9.0")

    // the car's vehicle service on localhost
    implementation("io.grpc:grpc-okhttp:1.62.2")
    implementation("io.grpc:grpc-stub:1.62.2")

    testImplementation(libs.junit)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
}
