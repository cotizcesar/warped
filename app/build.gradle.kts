plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.baselineprofile)  // PERF-16: embeds baseline-prof.txt into release
}

android {
    namespace = "com.warped"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    val versionMajor = 4
    val versionMinor = 0
    val versionPatch = 0
    val baseVersionCode = versionMajor * 10000 + versionMinor * 100 + versionPatch // 40000

    // CI build number from GitHub Actions (always increments per workflow run)
    val ciBuildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
    val versionCode = baseVersionCode * 1000 + ciBuildNumber // e.g. 10701001
    val versionName = "$versionMajor.$versionMinor.$versionPatch"

    val buildNativeFromSource =
        (project.findProperty("warped.buildNativeFromSource") as String?)?.toBoolean() ?: false

    defaultConfig {
        applicationId = "com.warped.app"
        minSdk = 28
        targetSdk = 36
        this.versionCode = versionCode
        this.versionName = versionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "LITERTLM_VERSION", "\"${libs.versions.litertlm.get()}\"")
        // Play policy (AI-generated content): in-app reports go to this address.
        // Set with -Pwarped.supportEmail=... or in gradle.properties; empty =
        // reports open the system share sheet instead.
        buildConfigField(
            "String",
            "SUPPORT_EMAIL",
            "\"${(project.findProperty("warped.supportEmail") as String?).orEmpty()}\""
        )
        // 32-bit ABIs excluded (2026-10-01): litertlm-android ships .so ONLY
        // for arm64-v8a/x86_64 — a 32-bit install would crash with
        // UnsatisfiedLinkError on first local-model load (the 1.7.1 vitals
        // crash class). 32-bit devices can't run multi-GB local models
        // anyway; x86_64 stays for emulators. Play serves per-ABI splits.
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        if (buildNativeFromSource) {
            externalNativeBuild {
                cmake {
                    arguments += listOf(
                        "-DCMAKE_BUILD_TYPE=Release",
                        "-DANDROID_STL=c++_shared",
                    )
                }
            }
        }
    }

    if (buildNativeFromSource) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    } else {
        sourceSets {
            getByName("main") {
                jniLibs.directories.add("build/prebuilt-jniLibs")
            }
        }
    }

    signingConfigs {
        create("release") {
            // Load signing props from local.properties (not committed to git)
            val propsFile = rootProject.file("local.properties")
            val props = mutableMapOf<String, String>()
            if (propsFile.exists()) {
                propsFile.readLines().forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty() && !trimmed.startsWith("#") && trimmed.contains("=")) {
                        val eq = trimmed.indexOf("=")
                        props[trimmed.substring(0, eq).trim()] = trimmed.substring(eq + 1).trim()
                    }
                }
            }
            storeFile = file(props["RELEASE_STORE_FILE"] ?: "keystore/warped-release.jks")
            storePassword = props["RELEASE_STORE_PASSWORD"] ?: ""
            keyAlias = props["RELEASE_KEY_ALIAS"] ?: "warped"
            keyPassword = props["RELEASE_KEY_PASSWORD"] ?: ""
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            // Package native function symbol tables (SYMBOL_TABLE) for Play
            // Vitals crash symbolication without bloating the AAB with ~900 MB
            // of DWARF debug info from llama.cpp + stable-diffusion.cpp.
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            // StrictMode enabled in Application.onCreate for debug builds
        }

    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        // Quick-task langdetect-library: ship ONLY the es+en profiles.
        // language-detector-0.6.jar bundles every language under languages/
        // and languages.shorttext/ (~1.7MB); the holder loads es+en only, so
        // strip the rest (generated from the 0.6 jar listing; keep es + en in
        // both dirs). Verified post-build via `unzip -l app-debug.apk |
        // grep languages/`. If a future task loads another locale, remove
        // its entry here — init failure is fail-safe (NULL → regex fallback).
        resources {
            excludes += setOf(
                "languages/gl", "languages/cy", "languages/ast", "languages/id",
                "languages/nl", "languages/ro", "languages/fa", "languages/pt",
                "languages/ar", "languages/hu", "languages/te", "languages/ko",
                "languages/ga", "languages/ta", "languages/ru", "languages/sl",
                "languages/bg", "languages/so", "languages/eu", "languages/mt",
                "languages/tl", "languages/th", "languages/zh-TW", "languages/sr",
                "languages/bn", "languages/et", "languages/an", "languages/ja",
                "languages/it", "languages/ht", "languages/fr", "languages/is",
                "languages/pl", "languages/hi", "languages/no", "languages/mk",
                "languages/da", "languages/hr", "languages/ml", "languages/pa",
                "languages/gu", "languages/de", "languages/kn", "languages/vi",
                "languages/br", "languages/af", "languages/mr", "languages/yi",
                "languages/ms", "languages/km", "languages/sq", "languages/ca",
                "languages/fi", "languages/oc", "languages/sw", "languages/ur",
                "languages/ne", "languages/el", "languages/tr", "languages/sk",
                "languages/be", "languages/zh-CN", "languages/he", "languages/cs",
                "languages/lv", "languages/sv", "languages/lt", "languages/uk",
                "languages.shorttext/id", "languages.shorttext/nl",
                "languages.shorttext/ro", "languages.shorttext/pt",
                "languages.shorttext/it", "languages.shorttext/fr",
                "languages.shorttext/pl", "languages.shorttext/no",
                "languages.shorttext/da", "languages.shorttext/de",
                "languages.shorttext/vi", "languages.shorttext/fi",
                "languages.shorttext/tr", "languages.shorttext/cs",
                "languages.shorttext/sv",
            )
        }
    }

    // Phase 53: expose Room exported schemas (app/schemas/<db-fqn>/*.json) as
    // androidTest assets so MigrationTestHelper.runMigrationsAndValidate can
    // resolve them on-device. assembleDebug regenerates 15.json before the test.
    sourceSets {
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xannotation-default-target=param-property")
    }
}

// AGP 8.x checkDebugClasspath fails with Gradle 8.13 due to Kotlin plugin
// pulling kotlin-reflect 2.2.x. This is a no-op lint task, not needed.
tasks.configureEach {
    if (name.startsWith("check") && name.endsWith("Classpath")) {
        enabled = false
    }
}

// Quick-task langdetect-library: drop the standalone listenablefuture ONLY
// from the APK runtime classpaths (see the implementation-exclude comment at
// the detector declaration). Test configurations are deliberately untouched.
configurations.configureEach {
    if (name == "debugRuntimeClasspath" || name == "releaseRuntimeClasspath") {
        exclude(group = "com.google.guava", module = "listenablefuture")
    }
}

dependencies {
    // Force Kotlin library versions to match the compiler
    implementation(platform(libs.kotlin.bom))

    // Compose BOM governs all Compose library versions
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    // LeakCanary 2.14 (Phase 61, LEAK-01): debug-only, auto-installs via ContentProvider
    debugImplementation(libs.leakcanary.android)

    // Lifecycle
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.process)

    // Navigation
    implementation(libs.navigation.compose)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    ksp(libs.hilt.androidx.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.hilt.work)

    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // Networking
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)

    // Serialization
    implementation(libs.kotlinx.serialization.json)

    // Coroutines
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    // HTML parsing (parse-only; never Jsoup.connect())
    implementation(libs.jsoup)

    // Coil 3 (OG thumbnails; disk cache = offline story; own OkHttp instance)
    implementation(libs.coil3.compose)
    implementation(libs.coil3.network.okhttp)

    // DataStore
    implementation(libs.datastore.preferences)

    // Play In-App Review (Phase 66, RATE-01/RATE-02)
    implementation(libs.play.review.ktx)

    // WorkManager
    implementation(libs.work.runtime.ktx)

    // Glance: "Ask Warped" home-screen widget (quick access)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)

    // Baseline Profiles (PERF-16): installs the release baseline profile on first run
    implementation(libs.profileinstaller)
    baselineProfile(project(":baselineprofile"))

    // Security
    implementation(libs.security.crypto)
    implementation(libs.sqlcipher)

    // LiteRT-LM (per LITE-01)
    implementation(libs.litertlm) {
        // litert 2.4.0 (via litertlm 0.20.0) pulls Play "ai-delivery"
        // 0.1.1-alpha01 (on-demand AI pack delivery) — unused by Warped and a
        // pre-release artifact the dependency audit forbids in release.
        exclude(group = "com.google.android.play", module = "ai-delivery")
    }

    // ONNX Runtime Android (on-device neural Voice TTS & MusicGen)
    implementation(libs.onnxruntime.android)

    // Highlights — syntax tokenization engine for code highlighting
    implementation(libs.highlights)

    // Language detection (Optimaize, offline; es+en short-text profiles only).
    // Excludes (Rule 3, build-blocking duplicates — NOT a Task-0 gate issue):
    // - com.intellij:annotations:12.0 duplicates org.jetbrains:annotations
    //   23.0.0 already in the graph (same org.jetbrains.annotations FQNs win;
    //   detector uses them as compile-only annotations, never reflectively).
    // - standalone listenablefuture:1.0 (via androidx.concurrent) duplicates
    //   the ListenableFuture class bundled inside guava-18.0. Dropped ONLY
    //   from the APK runtime classpaths below (not tests): at runtime the
    //   class resolves from guava-18 with an identical interface, and no app
    //   source references ListenableFuture directly (grep-verified).
    implementation(libs.langdetect.detector) {
        exclude(group = "com.intellij", module = "annotations")
    }

    // Immutable collections
    implementation(libs.kotlinx.collections.immutable)

    // Logging
    implementation(libs.timber)
    implementation(libs.errorprone.annotations)

    // Testing
    testImplementation(libs.junit5)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.coil3.test)
    androidTestImplementation(libs.uiautomator)
}

tasks.withType<Test> {
    // LiteRT-LM 0.20.0 ships class files built for Java 25 (major 69). D8
    // handles them for the APK, but JVM unit tests load them directly, so
    // tests run on a Java 25 launcher (auto-provisioned via foojay). Bytecode
    // target stays 17 and the Gradle daemon stays on 21.
    javaLauncher.set(
        javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) }
    )
    useJUnitPlatform {
        // 2026-10-04 sub-minute dev loop: -Pfast skips @Tag("slow")
        // (loopback-socket/timeout tests). Default and CI run everything.
        if (providers.gradleProperty("fast").isPresent) excludeTags("slow")
    }
    // 2026-10-04: 117 classes ran SEQUENTIALLY in one fork (Gradle
    // default maxParallelForks=1), so suite wall-time grew linearly
    // with every socket/timeout test. Fork test classes across N/2
    // cores (cap 4 — each fork loads the native test .so, and separate
    // processes stay isolated). ~3-4x faster on multi-core CI/dev.
    maxParallelForks = Runtime.getRuntime().availableProcessors().div(2).coerceIn(1, 4)
}

// Baseline-profile / macrobenchmark variants (added by the plugin) are never
// shipped: debug-sign them so profiles can be generated without the release
// keystore (the plugin copies release signing onto them otherwise).
androidComponents {
    onVariants(selector().all()) { variant ->
        val bt = variant.buildType.orEmpty()
        if (bt.startsWith("benchmark") || bt.startsWith("nonMinified")) {
            variant.signingConfig.setConfig(android.signingConfigs.getByName("debug"))
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

val buildNativeFromSourceFlag =
    (project.findProperty("warped.buildNativeFromSource") as String?)?.toBoolean() ?: false

val fetchPrebuiltNativeLibs = tasks.register<Exec>("fetchPrebuiltNativeLibs") {
    description = "Downloads and SHA-256 verifies prebuilt llama.cpp + stable-diffusion.cpp .so libraries."
    group = "build"
    commandLine("bash", "./scripts/fetch_native_libs.sh")
    workingDir = rootProject.projectDir
    standardOutput = System.out
    errorOutput = System.out
}

if (!buildNativeFromSourceFlag) {
    tasks.named("preBuild") {
        dependsOn(fetchPrebuiltNativeLibs)
    }
}

tasks.register<Exec>("auditDependencies") {
    description = "Fails if any Gallery anti-pattern dependency is present (kapt, firebase, moshi, gson, kotlin-reflect, ktor, mcp, tflite, mlkit-genai, appauth, compose-richtext, cameraX, datastore-proto)."
    group = "verification"
    commandLine("./scripts/audit-dependencies.sh")
    workingDir = rootProject.projectDir
    standardOutput = System.out
    errorOutput = System.out
}

tasks.register<Exec>("verify16KbAlignment") {
    description = "Fails if any shipped .so in the release artifact is not 16 KB-aligned (PAGE-01/03)."
    group = "verification"
    dependsOn("bundleRelease")
    commandLine("./scripts/check_elf_alignment.sh", "app/build/outputs/bundle/release/app-release.aab")
    workingDir = rootProject.projectDir
    standardOutput = System.out
    errorOutput = System.out
}

tasks.named("check") {
    dependsOn("auditDependencies")
}
