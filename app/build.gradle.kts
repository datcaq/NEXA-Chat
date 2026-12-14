plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.nexa.chat"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.nexa.chat"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    defaultConfig { buildConfigField("boolean", "CONTACTS_DEMO", "false") }

    defaultConfig { buildConfigField("boolean", "CONTACTS_REMOTE", "false") }

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        buildConfigField("String", "AUTH_BASE_URL", "\"\"")
    }

    buildTypes {
        debug {
            if (providers.gradleProperty("nexaDeviceB").orNull == "true") {
                applicationIdSuffix = ".deviceb"
            }
            manifestPlaceholders["nexaDebugNetworkConfig"] =
                if (providers.gradleProperty("nexaDisposableUserCa").orNull == "true")
                    "@xml/auth_disposable_network" else "@xml/auth_local_network"
            buildConfigField("boolean", "CONTACTS_DEMO", (providers.gradleProperty("nexaContactsDemo").orNull == "true").toString())
            buildConfigField("boolean", "CONTACTS_REMOTE", (providers.gradleProperty("nexaContactsRemote").orNull == "true").toString())
            val authUrl = providers.gradleProperty("nexaAuthBaseUrl").orNull.orEmpty()
            require(authUrl.none { it.isISOControl() || it == '\"' || it == '\\' })
            buildConfigField("String", "AUTH_BASE_URL", "\"${authUrl}\"")
        }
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
}

dependencies {
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-savedstate:2.8.7")
    implementation("androidx.lifecycle:lifecycle-livedata:2.8.7")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    testImplementation("androidx.arch.core:core-testing:2.2.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.libphonenumber)
    testImplementation(libs.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}
