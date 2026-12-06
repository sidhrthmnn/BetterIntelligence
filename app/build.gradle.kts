import java.net.URI
import java.security.MessageDigest

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
}

// Keep the Qualcomm SM8750 QNN runtime opt-outable for minimal CPU/Vulkan-only builds
// (-PbiQualcommNpu=false), while shipping QNN v79 + LiteRT dispatch by default on main.
val qualcommNpu = providers.gradleProperty("biQualcommNpu").map { it.toBooleanStrict() }.orElse(true)
val vulkanEnabled = providers.gradleProperty("biVulkan").map { it.toBooleanStrict() }.orElse(true)
val openclEnabled = providers.gradleProperty("biOpenCl").map { it.toBooleanStrict() }.orElse(true)
val qnnRuntime by configurations.creating { isTransitive = false }
val qualcommDispatch by configurations.creating { isTransitive = false }
val qualcommOutput = layout.buildDirectory.dir("generated/qualcomm-npu")
val prepareQualcommNpu by tasks.registering {
  notCompatibleWithConfigurationCache("Optional vendor extraction uses Gradle project copy operations")
  inputs.property("enabled", qualcommNpu)
  inputs.files(qnnRuntime, qualcommDispatch)
  outputs.dir(qualcommOutput)
  doLast {
    val output = qualcommOutput.get().asFile
    delete(output)
    if (qualcommNpu.get()) {
      val runtimeSha = MessageDigest.getInstance("SHA-256").digest(qnnRuntime.singleFile.readBytes())
        .joinToString("") { "%02x".format(it) }
      check(runtimeSha == "b507656e4031d8aa6a7ab0fecf725b941096737ad7440ad7ea288f7c9cc9d743") { "Qualcomm QNN runtime checksum mismatch" }
      copy {
        from(zipTree(qnnRuntime.singleFile))
        include("jni/arm64-v8a/libQnnHtp.so", "jni/arm64-v8a/libQnnSystem.so",
          "jni/arm64-v8a/libQnnHtpV79Stub.so", "jni/arm64-v8a/libQnnHtpV79Skel.so")
        into(output.resolve("jniLibs"))
        eachFile { path = path.removePrefix("jni/") }
        includeEmptyDirs = false
      }
      copy {
        from(zipTree(qnnRuntime.singleFile))
        include("LICENSE.pdf", "NOTICE.txt")
        into(output.resolve("assets/licenses/qualcomm-qnn-2.50.0"))
      }
      val dispatchSha = MessageDigest.getInstance("SHA-256").digest(qualcommDispatch.singleFile.readBytes())
        .joinToString("") { "%02x".format(it) }
      check(dispatchSha == "c37619fa0670466a150dce0cab46b76576f99f5ea995d6c687fa9acddc5fd7cf") { "Qualcomm dispatch runtime checksum mismatch" }
      copy {
        from(zipTree(qualcommDispatch.singleFile))
        include("jni/arm64-v8a/libLiteRtDispatch_Qualcomm.so")
        into(output.resolve("jniLibs"))
        eachFile { path = path.removePrefix("jni/") }
        includeEmptyDirs = false
      }
      val bridge = output.resolve("jniLibs/arm64-v8a/libLiteRtDispatch_Qualcomm.so")
      val sha = MessageDigest.getInstance("SHA-256").digest(bridge.readBytes())
        .joinToString("") { "%02x".format(it) }
      check(sha == "a5cdbc8da207eae2f9822fe6b19c61a8d26a584dbc71bb7a986b82195887a74e") { "Qualcomm dispatch binary checksum mismatch" }
      copy {
        from(zipTree(qualcommDispatch.singleFile))
        include("LICENSE", "THIRD_PARTY_NOTICE.txt")
        into(output.resolve("assets/licenses/litert-qualcomm-dispatch"))
      }
    } else output.mkdirs()
  }
}

val rustOutput = layout.buildDirectory.dir("generated/rust-core")
val buildRustCore by tasks.registering(Exec::class) {
  notCompatibleWithConfigurationCache("Native Cargo build uses the configured Android NDK environment")
  workingDir(rootProject.projectDir)
  inputs.dir(rootProject.file("rust-core/src"))
  inputs.files(rootProject.file("rust-core/Cargo.toml"), rootProject.file("rust-core/Cargo.lock"),
    rootProject.file("rust-core/rust-toolchain.toml"), rootProject.file("scripts/build_rust_core.py"))
  val abis = providers.gradleProperty("android.injected.build.abi").orElse("arm64-v8a,x86_64")
  inputs.property("abis", abis)
  outputs.dir(rustOutput)
  commandLine(System.getenv("BI_PYTHON") ?: "python", rootProject.file("scripts/build_rust_core.py").absolutePath,
    "--abis", abis.get(), "--output", rustOutput.get().asFile.absolutePath)
}

android {
  ndkVersion = "28.0.12433566"
  externalNativeBuild { cmake {
    path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1"
    System.getenv("BI_NATIVE_BUILD_DIR")?.let { buildStagingDirectory = file(it) }
  } }
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.betterintelligence.mobile"
    minSdk = 24
    ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    externalNativeBuild { cmake { arguments += listOf(
      "-DCMAKE_BUILD_TYPE=Release",
      "-DBI_ENABLE_VULKAN=${if (vulkanEnabled.get()) "ON" else "OFF"}",
      "-DBI_ENABLE_OPENCL=${if (openclEnabled.get()) "ON" else "OFF"}"
    ) } }
    targetSdk = 36
    versionCode = 50
    versionName = "3.1.7"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    manifestPlaceholders["localAiExported"] = "true"
    val reportForm = providers.gradleProperty("biReportFormUrl").orElse(
      "https://docs.google.com/forms/d/e/1FAIpQLSc3j0_wHSlidLtmFijmMbmUJgXynHP7ybdW6pyDCw5B8H4vAg/viewform"
    ).get().trim()
    if (reportForm.isNotBlank()) {
      val formUri = URI(reportForm)
      require(formUri.scheme == "https" && formUri.host != null && formUri.userInfo == null && formUri.fragment == null) {
        "biReportFormUrl must be a public HTTPS form URL"
      }
    }
    buildConfigField("String", "AI_REPORT_FORM_URL", '"' + URI(reportForm).toASCIIString() + '"')
    buildConfigField("boolean", "QUALCOMM_NPU_ENABLED", qualcommNpu.get().toString())
    val rustEnabled = providers.gradleProperty("biRustCore").map { it.toBooleanStrict() }.orElse(true)
    buildConfigField("boolean", "RUST_CORE_ENABLED", rustEnabled.get().toString())
    for (flag in listOf("MODEL_ROUTER", "QUERY_ROUTER", "REQUEST_GATE", "CONTEXT", "PASSAGE_RANKING")) {
      buildConfigField("boolean", "RUST_$flag", providers.gradleProperty("biRust$flag").map { it.toBooleanStrict() }.orElse(true).get().toString())
    }
  }

  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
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
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      signingConfig = signingConfigs.getByName("debug")
      // Side-by-side device validation preserves the user's Play installation.
      if (providers.gradleProperty("biValidationPackage").orNull == "true") {
        applicationIdSuffix = ".validation"
        resValue("string", "app_name", "BI Validation")
        // Opt-in isolated cross-process tests use a separate permission/package;
        // the ordinary validation app remains private.
        manifestPlaceholders["localAiExported"] = if (providers.gradleProperty("biIpcValidation").orNull == "true") "true" else "false"
      }
    }
  }
  compileOptions {
    isCoreLibraryDesugaringEnabled = true
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
    aidl = true
    resValues = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  // One frozen, test-only beta5 retrieval snapshot supports both JVM corpus
  // comparisons and opt-in real-device before/after probes; never ships in app.
  sourceSets.getByName("androidTest").kotlin.directories += "src/test/java/com/example/researchbaseline"
  sourceSets.getByName("androidTest").assets.directories += "src/test/resources"
  sourceSets.getByName("main").jniLibs.directories += qualcommOutput.get().dir("jniLibs").asFile.absolutePath
  sourceSets.getByName("main").assets.directories += qualcommOutput.get().dir("assets").asFile.absolutePath
  sourceSets.getByName("main").jniLibs.directories += rustOutput.get().dir("jniLibs").asFile.absolutePath
  sourceSets.getByName("main").assets.directories += rustOutput.get().dir("assets").asFile.absolutePath
  // Backend.NPU resolves vendor libraries via applicationInfo.nativeLibraryDir.
  if (qualcommNpu.get()) packaging.jniLibs.useLegacyPackaging = true
  // Never package the OpenCL build-time link stub; Android loads /vendor/lib64/libOpenCL.so via <uses-native-library>.
  packaging.jniLibs.excludes += "**/libOpenCL.so"
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
  androidResources {
    noCompress += listOf("gguf", "bin")
  }
}
tasks.named("preBuild") { dependsOn(prepareQualcommNpu, buildRustCore) }

tasks.withType<Test>().configureEach {
  maxHeapSize = System.getenv("BI_TEST_HEAP") ?: "3g"
  System.getenv("BI_TEST_TMP_DIR")?.let { systemProperty("java.io.tmpdir", it) }
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  if (qualcommNpu.get()) {
    qnnRuntime("com.qualcomm.qti:qnn-runtime:2.50.0@aar")
    qualcommDispatch("com.google.ai.edge.litert:litert-npu-runtime-qualcomm:2.4.0@aar")
  }
  implementation("org.jsoup:jsoup:1.23.2")
  implementation("androidx.work:work-runtime-ktx:2.11.2")
  coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
  implementation(platform(libs.androidx.compose.bom))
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
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // Real LiteRT-LM runtime used only for explicitly downloaded .litertlm models.
  implementation(libs.litertlm.android)
  constraints {
    implementation(libs.androidx.fragment) {
      because("LiteRT-LM's Play Services dependency otherwise resolves the outdated Fragment 1.1.0")
    }
  }
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
}
