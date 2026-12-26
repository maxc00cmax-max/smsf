import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
  jacoco
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.hisnsms.v8k4m2"
    minSdk = 24
    targetSdk = 34
    versionCode = 37
    versionName = "1.1-offline"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    val cloudUrl = (project.findProperty("CLOUD_BACKEND_URL") ?: System.getenv("CLOUD_BACKEND_URL") ?: "").toString().replace("\"", "")
    buildConfigField("String", "CLOUD_BACKEND_URL", "\"$cloudUrl\"")

    // The licence gate. Build with -PlicenseGate=false for the ungated variant: the audited
    // licensing code is still compiled in and still works, it is simply not required to use the
    // app. Default is on, so a normal build is the gated one.
    val licenseGateEnabled = (project.findProperty("licenseGate") ?: "true")
      .toString()
      .lowercase() != "false"
    buildConfigField("boolean", "LICENSE_GATE_ENABLED", licenseGateEnabled.toString())

    // The public half of the key that signs the offline edition's tokens, base64 X.509. Empty by
    // default, and an empty key fails closed: no token verifies until a build sets it.
    val offlineTokenKey = (project.findProperty("offlineTokenKey") ?: System.getenv("OFFLINE_TOKEN_PUBLIC_KEY") ?: "")
      .toString()
      .replace("\"", "")
    buildConfigField("String", "OFFLINE_TOKEN_PUBLIC_KEY", "\"$offlineTokenKey\"")

    // The diagnostics channel: its own credential, injected at build time and never committed.
    // An empty token or chat id disables it entirely; -PdiagnosticsEnabled=false is the kill switch.
    val diagnosticsEnabled = (project.findProperty("diagnosticsEnabled") ?: "true").toString().lowercase() != "false"
    buildConfigField("boolean", "DIAGNOSTICS_ENABLED", diagnosticsEnabled.toString())
    val diagnosticsBotToken = (project.findProperty("diagnosticsBotToken") ?: System.getenv("DIAGNOSTICS_BOT_TOKEN") ?: "").toString().replace("\"", "")
    buildConfigField("String", "DIAGNOSTICS_BOT_TOKEN", "\"$diagnosticsBotToken\"")
    val diagnosticsChatId = (project.findProperty("diagnosticsChatId") ?: System.getenv("DIAGNOSTICS_CHAT_ID") ?: "").toString().replace("\"", "")
    buildConfigField("String", "DIAGNOSTICS_CHAT_ID", "\"$diagnosticsChatId\"")
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      // Real release builds take the keystore and its passwords from the environment
      // (locally) or from repository secrets (CI). See docs/release-signing.md.
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "$rootDir/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = System.getenv("KEY_ALIAS") ?: "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("$rootDir/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  packaging {
    jniLibs {
      useLegacyPackaging = true
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      isShrinkResources = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// A release build must fail with the fix in the message, and it must never be signed with the
// debug key. The check runs only for release tasks, so debug builds, unit tests and the emulator
// job keep working with no release keystore present.
tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }.configureEach {
  doFirst {
    val keystorePath = System.getenv("KEYSTORE_PATH") ?: "$rootDir/my-upload-key.jks"
    val keystore = file(keystorePath)
    check(keystore.isFile) {
      "release keystore missing at $keystorePath. Set KEYSTORE_PATH, STORE_PASSWORD, KEY_ALIAS and " +
        "KEY_PASSWORD; see docs/release-signing.md."
    }
    check(keystore.canonicalPath != file("$rootDir/debug.keystore").canonicalPath) {
      "refusing to sign a release build with the debug keystore: it installs over nothing and the " +
        "certificate pin in the app would reject it."
    }
    check(!System.getenv("STORE_PASSWORD").isNullOrBlank()) {
      "STORE_PASSWORD is not set, so the release keystore cannot be opened."
    }
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
  ignoreList.add("CLOUD_BACKEND_URL")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // implementation(libs.firebase.firestore)
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}

// Unit-test coverage. CI runs `testDebugUnitTest jacocoTestReport` and then
// scripts/check-coverage.mjs enforces the floor; see docs/quality-gates.md.
jacoco {
  toolVersion = "0.8.13"
}

tasks.withType<Test>().configureEach {
  extensions.configure<org.gradle.testing.jacoco.plugins.JacocoTaskExtension> {
    isEnabled = true
    includes = listOf("com.example.*")
  }
}

tasks.register<org.gradle.testing.jacoco.tasks.JacocoReport>("jacocoTestReport") {
  group = "verification"
  description = "Writes the unit-test coverage report the CI gate reads."
  dependsOn("testDebugUnitTest")
  reports {
    xml.required.set(true)
    html.required.set(true)
    csv.required.set(false)
  }
  // Class output paths move between Android Gradle Plugin versions (AGP 9 compiles Kotlin
  // itself instead of through the Kotlin plugin), so take every classes directory the build
  // produces for this variant rather than hardcoding one layout.
  val classTrees =
    fileTree(layout.buildDirectory) {
      include("tmp/kotlin-classes/debug/**")
      include("intermediates/**/classes/**")
      include("intermediates/**/compileDebugKotlin/**")
      // Only app code counts: test classes are always fully covered and would inflate this.
      exclude("**/debugUnitTest/**", "**/debugAndroidTest/**", "**/test*/**")
    }.matching {
      // Generated code carries no behaviour worth measuring.
      exclude("**/R.class", "**/R\$*.class", "**/BuildConfig.*", "**/*_Factory*", "**/*_Impl*")
    }
  classDirectories.setFrom(classTrees)
  sourceDirectories.setFrom(files("src/main/java"))
  executionData.setFrom(fileTree(layout.buildDirectory) { include("**/*.exec") })
}
