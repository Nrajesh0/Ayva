plugins {
  alias(libs.plugins.kotlin.android)
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
}

// Without a CI shard selection, Gradle runs the complete suite as usual.
val unitTestShard = providers.gradleProperty("ayvaUnitTestShard").orNull?.toInt()
val unitTestShardCount = providers.gradleProperty("ayvaUnitTestShardCount").orNull?.toInt() ?: 1
require((unitTestShard ?: 0) in 0 until unitTestShardCount)

android {
  namespace = "com.focusbyrj.app"
  compileSdk = 35

  defaultConfig {
    applicationId = "com.focusbyrj.app"
    multiDexEnabled = true
    minSdk = 31 // Android 12 and newer.
    targetSdk = 35
    versionCode = 162
    versionName = "2.0.62"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  signingConfigs {
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      val keystoreFile = file(keystorePath)
      if (keystoreFile.exists()) {
        storeFile = keystoreFile
        storePassword = System.getenv("STORE_PASSWORD")
        keyAlias = System.getenv("KEY_ALIAS") ?: "my-app-key"
        keyPassword = System.getenv("KEY_PASSWORD")
      }
    }
  }

  lint {
    abortOnError = true
    checkReleaseBuilds = true
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      isCrunchPngs = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")

      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      if (file(keystorePath).exists()) {
          signingConfig = signingConfigs.getByName("release")
      }
    }
    debug {
      // Reuse an existing local development key, or let AGP generate its standard
      // debug key on a fresh checkout. Verification must not require private keys.
      signingConfig = signingConfigs.getByName(if (file("${rootDir}/debug.keystore").exists()) "debugConfig" else "debug")
      ndk {
        abiFilters += listOf("arm64-v8a", "x86_64")
      }
    }
  }

  bundle {
    language { enableSplit = true }
    density { enableSplit = true }
    abi { enableSplit = true }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        if (unitTestShard != null) {
          // Keep nested classes together. Filter compiled classes so new tests join automatically.
          val index = unitTestShard
          val count = unitTestShardCount
          it.inputs.property("ayvaUnitTestPartition", "$index/$count")
          it.exclude(org.gradle.api.specs.Spec<org.gradle.api.file.FileTreeElement> { file ->
            !file.isDirectory && file.name.endsWith(".class") &&
              Math.floorMod(file.name.removeSuffix(".class").substringBefore('$').hashCode(), count) != index
          })
        }
        it.maxHeapSize = "2048m"
        // Robolectric resets Android queues between tests, but application IO jobs can
        // outlive a sandbox. Keep their locks and native graphics state within a class.
        it.forkEvery = 1
        if (System.getenv("CI") == "true") {
          it.maxParallelForks = 2
        }
        it.testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
      }
    }
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }

  packaging {
    // Preserve the existing compressed code payload when raising minSdk; AGP
    // otherwise stores DEX uncompressed on Android 12+, enlarging the download.
    dex.useLegacyPackaging = true
    // Preserve packaging of remaining native dependencies.
    jniLibs.useLegacyPackaging = true
    resources {
      excludes += listOf(
        "kotlin-tooling-metadata.json",
        "META-INF/*.version",
        "META-INF/DEPENDENCIES",
        "META-INF/LICENSE",
        "META-INF/LICENSE.txt",
        "META-INF/license.txt",
        "META-INF/NOTICE",
        "META-INF/NOTICE.txt",
        "META-INF/notice.txt",
        "META-INF/ASL2.0",
        "META-INF/*.kotlin_module"
      )
    }
  }
}

kotlin {
  compilerOptions {
    jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
  }
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
  // Core Android
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.dynamicanimation)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.work.runtime.ktx)
  testImplementation(libs.androidx.work.testing)
  implementation("androidx.fragment:fragment-ktx:1.6.2")
  implementation("androidx.appcompat:appcompat:1.6.1")

  // Compose
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)

  // Compose Navigation & Lifecycle
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)

  // Coroutines
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.android)

  // Room
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)
  implementation(libs.sqlcipher.android)
  implementation(libs.argon2kt)
  // RFC 9180 HPKE for write-only archiving; no global JCA provider registration.
  implementation(libs.bouncycastle.bcprov)

  // QR Generation for PC Sync
  implementation(libs.zxing.core)

  // Coil for Note Image Attachments
  implementation("io.coil-kt:coil-compose:2.7.0")

  // Palette for UI tinting
  implementation("androidx.palette:palette-ktx:1.0.0")

  // Lottie Animation
  implementation("com.airbnb.android:lottie:6.4.0")
  implementation("com.airbnb.android:lottie-compose:6.4.0")

  // Rive Animation Runtime
  implementation("app.rive:rive-android:10.0.1")

  // Testing
  testImplementation(libs.junit)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  testImplementation(libs.androidx.compose.ui.test.junit4)

  // Android Testing
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)

  // Debug Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
}
