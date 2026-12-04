import java.io.File
import java.net.HttpURLConnection
import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.smrp.launcher"
    compileSdk = 34
    ndkVersion = "26.2.11394342"

    defaultConfig {
        applicationId = "com.smrp.launcher"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
        prefab = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.intuit.sdp:sdp-android:1.1.0")
    implementation("com.bytedance.android:shadowhook:1.0.9")

    // Coil for animated GIF loading background fallback (ImageDecoderDecoder / GifDecoder)
    implementation("io.coil-kt:coil:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")

    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

val fetchNativeLibs by tasks.registering {
    group = "build setup"
    description = "Ensures jniLibs ABI directories exist and verifies prebuilt native libraries."

    val jniLibsDir = file("src/main/jniLibs")
    val abis = listOf("arm64-v8a", "armeabi-v7a")

    // TODO: Replace with your exact prebuilt .so URLs if hosting libGTASA.so/libbass.so remotely
    val prebuiltNativeLibraries = listOf(
        Triple("arm64-v8a", "libGTASA.so", "https://test-webhost.n0f.xyz/libs/arm64-v8a/libGTASA.so"),
        Triple("arm64-v8a", "libbass.so", "https://test-webhost.n0f.xyz/libs/arm64-v8a/libbass.so"),
        Triple("armeabi-v7a", "libGTASA.so", "https://test-webhost.n0f.xyz/libs/armeabi-v7a/libGTASA.so"),
        Triple("armeabi-v7a", "libbass.so", "https://test-webhost.n0f.xyz/libs/armeabi-v7a/libbass.so")
    )

    doLast {
        abis.forEach { abi ->
            val abiDir = File(jniLibsDir, abi)
            if (!abiDir.exists()) {
                abiDir.mkdirs()
                logger.lifecycle("[fetchNativeLibs] Created directory: ${abiDir.absolutePath}")
            }
        }

        prebuiltNativeLibraries.forEach { (abi, fileName, urlString) ->
            val targetDir = File(jniLibsDir, abi)
            if (!targetDir.exists()) targetDir.mkdirs()
            val targetFile = File(targetDir, fileName)

            val expectedMachine = if (abi == "arm64-v8a") 183 else 40
            if (targetFile.exists() && targetFile.length() >= 20L) {
                val elfHead = ByteArray(20)
                targetFile.inputStream().use { it.read(elfHead) }
                val machine = (elfHead[18].toInt() and 0xFF) or ((elfHead[19].toInt() and 0xFF) shl 8)
                if (machine != expectedMachine) {
                    logger.warn("[fetchNativeLibs] ABI MISMATCH: $abi/$fileName has ELF machine=$machine (expected $expectedMachine for $abi)")
                } else {
                    logger.lifecycle("[fetchNativeLibs] Found valid $abi/$fileName (${targetFile.length()} bytes)")
                }
                return@forEach
            }

            logger.lifecycle("[fetchNativeLibs] Missing $abi/$fileName -> checking $urlString")
            val tempFile = File(targetDir, "$fileName.tmp")
            try {
                val connection = (URI.create(urlString).toURL().openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "SMRP-Launcher-Gradle/1.0")
                }

                try {
                    val code = connection.responseCode
                    if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                        logger.warn("[fetchNativeLibs] HTTP 404 Not Found: $urlString - verify exact filename on your host.")
                        return@forEach
                    }
                    if (code !in 200..299) {
                        logger.warn("[fetchNativeLibs] HTTP $code for $urlString: ${connection.responseMessage}")
                        return@forEach
                    }

                    connection.inputStream.use { input ->
                        tempFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }

                    if (!tempFile.exists() || tempFile.length() < 4L) {
                        tempFile.delete()
                        logger.warn("[fetchNativeLibs] Empty payload from $urlString - skipped.")
                        return@forEach
                    }

                    val header = ByteArray(4)
                    tempFile.inputStream().use { it.read(header) }
                    val isElf = header[0] == 0x7F.toByte() &&
                        header[1] == 'E'.code.toByte() &&
                        header[2] == 'L'.code.toByte() &&
                        header[3] == 'F'.code.toByte()

                    if (!isElf) {
                        tempFile.delete()
                        logger.warn("[fetchNativeLibs] $urlString returned non-ELF content - skipped.")
                        return@forEach
                    }

                    if (targetFile.exists()) targetFile.delete()
                    if (!tempFile.renameTo(targetFile)) {
                        tempFile.copyTo(targetFile, overwrite = true)
                        tempFile.delete()
                    }
                    logger.lifecycle("[fetchNativeLibs] Downloaded $abi/$fileName (${targetFile.length()} bytes)")
                } finally {
                    connection.disconnect()
                }
            } catch (e: Exception) {
                tempFile.delete()
                logger.warn("[fetchNativeLibs] Failed to download $urlString (${e.javaClass.simpleName}: ${e.message})")
            }
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(fetchNativeLibs)
}
