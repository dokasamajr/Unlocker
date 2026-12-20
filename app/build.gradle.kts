plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

import java.util.Properties

val enableApkUpdates = providers.gradleProperty("ENABLE_APK_UPDATES").orNull?.toBooleanStrictOrNull() ?: true

val keystoreProps = Properties().apply {
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.isFile) {
        propsFile.inputStream().use { load(it) }
    }
}

base {
    archivesName.set("unlocker-app")
}

android {
    namespace = "com.unlocker.app"
    compileSdk = 37
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.unlocker.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.0.1"
        buildConfigField("String", "GITHUB_REPO", "\"dokasamajr/Unlocker\"")
        buildConfigField("boolean", "ENABLE_APK_UPDATES", enableApkUpdates.toString())

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    signingConfigs {
        create("release") {
            val storePath = keystoreProps.getProperty("storeFile")
                ?: System.getenv("KEYSTORE_PATH")
            if (!storePath.isNullOrBlank()) {
                storeFile = file(storePath)
            }
            storePassword = keystoreProps.getProperty("storePassword")
                ?: System.getenv("KEYSTORE_PASSWORD")
            keyAlias = keystoreProps.getProperty("keyAlias")
                ?: System.getenv("KEY_ALIAS")
            keyPassword = keystoreProps.getProperty("keyPassword")
                ?: System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val releaseSigning = signingConfigs.getByName("release")
            if (releaseSigning.storeFile != null) {
                signingConfig = releaseSigning
            }
        }
    }

    if (enableApkUpdates) {
        sourceSets {
            getByName("debug").manifest.srcFile("src/apkUpdates/AndroidManifest.xml")
            getByName("release").manifest.srcFile("src/apkUpdates/AndroidManifest.xml")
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

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

val generatedJniLibsDir = layout.buildDirectory.dir("generated/hevJniLibs")

android.sourceSets.getByName("main").jniLibs.directories.add("build/generated/hevJniLibs")

val ndkDirProvider = androidComponents.sdkComponents.ndkDirectory

val buildHevTunnel = tasks.register<Exec>("buildHevTunnel") {
    group = "build"
    description = "Builds libhev-socks5-tunnel.so via ndk-build"

    val jniDir = file("src/main/jni")
    val objOutDir = layout.buildDirectory.dir("intermediates/hevNdkObj")
    val libsOutDir = generatedJniLibsDir

    inputs.dir(jniDir)
    outputs.dir(libsOutDir)
    mustRunAfter(tasks.matching { it.name.startsWith("configureCMake") })

    doFirst {
        val ndkDir = ndkDirProvider.get().asFile
        val isWindows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
        val ndkBuildExec = if (isWindows) {
            ndkDir.resolve("ndk-build.cmd")
        } else {
            ndkDir.resolve("ndk-build")
        }
        executable = ndkBuildExec.absolutePath
        args(
            "-j${Runtime.getRuntime().availableProcessors()}",
            "NDK_PROJECT_PATH=${objOutDir.get().asFile.absolutePath}",
            "NDK_LIBS_OUT=${libsOutDir.get().asFile.absolutePath}",
            "APP_BUILD_SCRIPT=${jniDir.resolve("Android.mk").absolutePath}",
            "NDK_APPLICATION_MK=${jniDir.resolve("Application.mk").absolutePath}",
        )
    }

    doLast {
        libsOutDir.get().asFile.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".so") }
            .forEach { it.delete() }
    }
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach {
    dependsOn(buildHevTunnel)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
