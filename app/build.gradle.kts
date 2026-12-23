import java.net.URI
plugins {
    alias(libs.plugins.android.application)
}

// Explicit -P opt-in only. User/global gradle.properties cannot activate staging.
val stagingPrefix = "nexaStage"
val stagingGates = mapOf(
    "PeerAvatar" to "PEER_AVATAR",
    "GroupQr" to "GROUP_QR",
    "Group" to "GROUP",
    "GroupLifecycle" to "GROUP_LIFECYCLE",
    "DirectRetirement" to "DIRECT_RETIREMENT",
    "Media" to "MEDIA",
    "Calling" to "CALLING",
    "DisposableLab" to "DISPOSABLE_LAB"
)
val stagingArguments = gradle.startParameter.projectProperties.filterKeys {
    it.startsWith(stagingPrefix, ignoreCase = true)
}
require(stagingArguments.keys.all { it in stagingGates.keys.map { key -> stagingPrefix + key } }) {
    "Unknown nexaStage flag"
}
require(stagingArguments.values.all { it == "true" || it == "false" }) {
    "Staging flags require exactly true or false"
}

// A remote or ordinary debug APK must never carry the in-memory contacts fixture.
val contactsDemo = gradle.startParameter.projectProperties["nexaContactsDemo"] == "true"
require(!contactsDemo || providers.gradleProperty("nexaContactsRemote").orNull != "true") {
    "Choose either local demo contacts or remote contacts"
}

val officialCalls = gradle.startParameter.projectProperties["nexaOfficialCalling"] == "true"
fun configuredOrigin(key: String, scheme: String): String {
    val value = gradle.startParameter.projectProperties[key].orEmpty()
    if (value.isEmpty()) return value
    val uri = URI(value)
    require(uri.scheme == scheme && uri.host != null && uri.rawAuthority == value.substringAfter("://")
        && uri.userInfo == null && uri.port != 0 && uri.port <= 65535)
    return value
}
val sfuOrigin = configuredOrigin("nexaCallingSfu", "wss")
android {
    sourceSets.getByName("release").java.srcDir("src/contactsReal/java")
    if (contactsDemo) {
        sourceSets.getByName("debug").java.srcDirs("src/contactsDemo/java", "src/contactsFixture/java")
    } else {
        sourceSets.getByName("debug").java.srcDir("src/contactsReal/java")
        sourceSets.getByName("androidTest").java.srcDir("src/contactsFixture/java")
    }
    // Only tests may compile in-memory conversation fixtures.
    sourceSets.getByName("test").java.srcDir("src/sharedTest/java")
    sourceSets.getByName("androidTest").java.srcDir("src/sharedTest/java")
    if (gradle.startParameter.projectProperties["tv2LiveKitTest"] == "true") {
        sourceSets.getByName("androidTest").kotlin.srcDir("src/sfuTest/kotlin")
    }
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

    defaultConfig { buildConfigField("String", "CALL_SFU", "\"$sfuOrigin\"") }
    buildTypes {
        debug {
            val wireTrial = providers.gradleProperty("nexaPremiumWireTrial").orNull == "true"
            buildConfigField("boolean", "PREMIUM_WIRE_TRIAL", wireTrial.toString())
            stagingGates.forEach { (key, field) ->
                buildConfigField("boolean", "STAGE_$field", stagingArguments[stagingPrefix + key] ?: "false")
            }
            if (providers.gradleProperty("nexaDeviceB").orNull == "true") {
                applicationIdSuffix = ".deviceb"
            }
            manifestPlaceholders["nexaDebugNetworkConfig"] =
                if (providers.gradleProperty("nexaDisposableUserCa").orNull == "true")
                    "@xml/auth_disposable_network" else "@xml/auth_local_network"
            buildConfigField("boolean", "CONTACTS_DEMO", contactsDemo.toString())
            buildConfigField("boolean", "CONTACTS_REMOTE", (providers.gradleProperty("nexaContactsRemote").orNull == "true").toString())
            val authUrl = providers.gradleProperty("nexaAuthBaseUrl").orNull.orEmpty()
            require(authUrl.none { it.isISOControl() || it == '\"' || it == '\\' })
            buildConfigField("String", "AUTH_BASE_URL", "\"${authUrl}\"")
        }
        release {
            stagingGates.values.forEach { field ->
                buildConfigField("boolean", "STAGE_$field", "false")
            }
            if (officialCalls) {
                val origin = configuredOrigin("nexaAuthBaseUrl", "https")
                require(origin.isNotEmpty())
                buildConfigField("String", "AUTH_BASE_URL", "\"$origin\"")
                buildConfigField("boolean", "CONTACTS_REMOTE", "true")
                buildConfigField("boolean", "STAGE_CALLING", "true")
            }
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
    implementation("io.github.webrtc-sdk:android:150.7871.10")
    implementation("io.livekit:livekit-android:2.32.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.mlkit:language-id:17.0.6")
    implementation("com.google.mlkit:translate:17.0.3")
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
