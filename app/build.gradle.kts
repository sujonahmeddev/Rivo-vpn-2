import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "app.rivo.vpn"
  compileSdk = 34

  // Which ABIs this build packages. -PabiSet=... narrows it (CI uses two passes:
  // the ARM pass with the universal APK, then the x86 pass for emulators).
  //
  // ndk.abiFilters is what actually decides the native libraries inside an APK,
  // including the universal one. splits.include only decides which *split*
  // APKs are generated - a universal APK still packs every ABI in the project,
  // which is how it grew to 131 MiB and stopped installing on older phones.
  val abiSet: List<String> = (project.findProperty("abiSet") as String?)
    ?.split(',')
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?: listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

  defaultConfig {
    applicationId = "app.rivo.vpn"
    // Android 5.0. Nothing in this app needs a newer platform: every API 23+
    // call is behind a Build.VERSION check or routed through an androidx
    // compat helper (e.g. ContextCompat.getSystemService for
    // NotificationManager, which is API 23 on the framework but API 1 in
    // androidx.core). The native cores are built against the API 21 clang
    // target in CI for the same reason. Raising this again would silently stop
    // the app installing on 5.x/6.x phones, which is exactly the "it will not
    // install" report this bump fixes.
    minSdk = 21
    targetSdk = 34
    versionCode = 10114
    versionName = "1.1.14"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    ndk {
      // Keeps the universal APK down to the ABIs this pass actually needs.
      abiFilters.clear()
      abiFilters.addAll(abiSet)
    }

    // Pinned sing-box release bundled as libsingbox-core.so (verified in CI).
    // Surfaced in About → open source licenses.
    buildConfigField("String", "SING_BOX_VERSION", "\"1.14.6\"")
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      // The AI Studio keystore is gitignored and absent on CI runners. When it
      // is missing, fall back to the standard Android debug keystore
      // (~/.android/debug.keystore) so `assembleDebug` works on a clean
      // checkout without weakening anything: this key only ever signs debug
      // builds. Release signing is untouched and still requires the real
      // keystore via KEYSTORE_PATH/secrets.
      val projectDebugKeystore = file("${rootDir}/debug.keystore")
      storeFile = if (projectDebugKeystore.exists()) {
        projectDebugKeystore
      } else {
        file("${System.getProperty("user.home")}/.android/debug.keystore")
      }
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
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

  // Per-ABI split APKs for size control. The default (no property) build is
  // still one universal APK with all four ABIs for BOTH native cores; CI passes
  // -PsplitApks=true to additionally emit one APK per ABI.
  //
  // -PabiSet=... narrows which ABIs a build produces, and the universal APK is
  // only emitted for the ARM set. Rationale: the universal APK is what people
  // download when they do not know their phone's CPU, and the old one carried
  // all four ABIs - eight native cores, 131 MiB - which is exactly what fails
  // to install: old phones run out of memory parsing it and a mobile download
  // arrives truncated. Every phone is ARM, so an APK with arm64-v8a plus
  // armeabi-v7a installs on any of them (a 64-bit phone can run the 32-bit
  // libraries; the reverse is not true, which is why both are kept). The x86
  // ABIs are emulator/tablet only and are built in a second pass, without a
  // universal APK, so their per-ABI files stay small.
  splits {
    abi {
      isEnable = (project.findProperty("splitApks") as String?)?.toBoolean() ?: false
      reset()
      include(*abiSet.toTypedArray())
      // Only the ARM pass emits a universal APK: that is the file people
      // download when they do not know their CPU, and it must install on any
      // phone. arm64-v8a + armeabi-v7a covers every phone (a 64-bit phone runs
      // the 32-bit libraries, not the reverse).
      isUniversalApk = abiSet.contains("arm64-v8a") && abiSet.contains("armeabi-v7a")
    }
  }

  packaging {
    jniLibs {
      useLegacyPackaging = true
    }
  }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      // Robolectric boots a full graphics stack per sandbox; a Compose UI
      // suite with eleven-card screens needs more than the default heap.
      all {
        it.maxHeapSize = "2g"
        // Surface test stdout in the CI step log; the suite prints ::error::
        // annotations when it wants to explain a failure (see PlusFlow test).
        it.testLogging {
          showStandardStreams = true
          events("failed", "skipped")
        }
        // Robolectric resolves its android-all jar itself at test runtime. CI
        // pre-downloads it (with retries) into this directory so a flaky
        // Maven Central connection cannot fail the whole job.
        val robolectricDeps = System.getenv("ROBOLECTRIC_DEPS_DIR")
        if (!robolectricDeps.isNullOrBlank()) {
          it.systemProperty("robolectric.dependency.dir", robolectricDeps)
        }
      }
    }
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.appcompat)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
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
  implementation(libs.jsch)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.serialization.json)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.zxing.core)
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
}
