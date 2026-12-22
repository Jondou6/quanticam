import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing comes from the QC_KEYSTORE, QC_KEYSTORE_PASSWORD, QC_KEY_ALIAS and QC_KEY_PASSWORD environment
// variables (CI secrets). A release build without all four stops with an error (the checkReleaseSigning task); it is
// never signed with the debug key behind your back.
//
// Exception, for local test builds only: ./gradlew assembleRelease -PallowDebugSignedRelease=true signs the release
// build with the debug key, and its version name ends in "-DEBUG-SIGNED" so it can't pass for a real release.
// Such an APK can't be published to Google Play or update a properly signed install.
val signingVars = listOf("QC_KEYSTORE", "QC_KEYSTORE_PASSWORD", "QC_KEY_ALIAS", "QC_KEY_PASSWORD")
val keyFile = System.getenv("QC_KEYSTORE")?.takeIf { it.isNotBlank() }?.let { file(it) }
val releaseSigningProblem: String? = run {
    val missing = signingVars.filter { System.getenv(it).isNullOrBlank() }
    when {
        missing.isNotEmpty() -> "Release signing isn't set up: ${missing.joinToString(", ")} ${if (missing.size == 1) "is" else "are"} not set."
        keyFile?.isFile != true -> "Release signing isn't set up: QC_KEYSTORE points to ${keyFile?.path}, which doesn't exist."
        else -> null
    }
}
// Auto-upload signs in to Dropbox with this app key, from dropbox.com/developers/apps. It is public by design (the sign-in
// uses PKCE, so there is no secret), but an empty one leaves auto-upload out of the build.
val dropboxKey = (findProperty("quanticam.dropboxKey") as String?)?.trim().orEmpty()

val debugSignedReleaseAllowed = (findProperty("allowDebugSignedRelease") as String?)?.toBoolean() == true

android {
    namespace = "com.quantisheet.quanticam"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.quantisheet.quanticam"
        minSdk = 27
        targetSdk = 36
        versionCode = 2
        versionName = "0.2"
        buildConfigField("String", "DROPBOX_KEY", "\"$dropboxKey\"")
        manifestPlaceholders["dropboxScheme"] = "db-" + dropboxKey.ifEmpty { "none" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseSigningProblem == null) create("release") {
            storeFile = keyFile
            storePassword = System.getenv("QC_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("QC_KEY_ALIAS")
            keyPassword = System.getenv("QC_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = when {
                releaseSigningProblem == null -> signingConfigs.getByName("release")
                debugSignedReleaseAllowed -> signingConfigs.getByName("debug")
                else -> null // checkReleaseSigning stops the build before anything is packaged
            }
            if (releaseSigningProblem != null && debugSignedReleaseAllowed) versionNameSuffix = "-DEBUG-SIGNED"
        }
    }

    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions { animationsDisabled = true }
    // Test helpers used on the computer and on the emulator alike.
    sourceSets { listOf("test", "androidTest").forEach { getByName(it).kotlin.srcDir("src/sharedTest/java") } }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

// Runs before every release build (assembleRelease, bundleRelease, installRelease...). Debug builds don't need it.
val checkReleaseSigning by tasks.registering {
    group = "verification"
    description = "Stops a release build that has no release signing key."
    val problem = releaseSigningProblem
    val allowed = debugSignedReleaseAllowed
    doLast {
        when {
            problem == null -> logger.lifecycle("Release signing: using the key in QC_KEYSTORE.")
            allowed -> logger.warn("WARNING: $problem This release build is signed with the DEBUG key (-PallowDebugSignedRelease=true). For local testing only: don't publish it.")
            else -> throw GradleException(
                "$problem\nSet QC_KEYSTORE (path to the keystore file), QC_KEYSTORE_PASSWORD, QC_KEY_ALIAS and QC_KEY_PASSWORD. " +
                    "For a local test build only, add -PallowDebugSignedRelease=true to sign it with the debug key."
            )
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkReleaseSigning) }

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    val camerax = "1.5.0"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-video:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("androidx.camera:camera-effects:$camerax")
    implementation("androidx.exifinterface:exifinterface:1.4.1")

    val bom = platform("androidx.compose:compose-bom:2025.07.00")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("androidx.work:work-runtime-ktx:2.10.3")
    implementation("androidx.browser:browser:1.8.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517") // the real thing; Android's is a stub in unit tests
    androidTestImplementation(bom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
}
