import java.net.HttpURLConnection
import java.net.URL

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val handModelFile = layout.projectDirectory.file("src/main/assets/hand_landmarker.task")

val prepareHandLandmarkerModel by tasks.registering {
    outputs.file(handModelFile)
    doLast {
        val target = handModelFile.asFile
        if (!target.exists() || target.length() < 1_000_000L) {
            target.parentFile.mkdirs()
            val modelUrl = URL(
                "https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task"
            )
            val temporary = target.resolveSibling("${target.name}.part")
            var lastFailure: Exception? = null
            repeat(3) { attempt ->
                var connection: HttpURLConnection? = null
                try {
                    temporary.delete()
                    connection = modelUrl.openConnection() as HttpURLConnection
                    connection.connectTimeout = 30_000
                    connection.readTimeout = 120_000
                    connection.instanceFollowRedirects = true
                    connection.setRequestProperty("User-Agent", "MotionFlow-Build/1.1")
                    connection.connect()
                    check(connection.responseCode in 200..299) {
                        "Model download failed with HTTP ${connection.responseCode}"
                    }
                    connection.inputStream.use { input ->
                        temporary.outputStream().buffered().use { output ->
                            input.copyTo(output)
                        }
                    }
                    check(temporary.isFile && temporary.length() >= 1_000_000L) {
                        "Downloaded hand model is missing or unexpectedly small"
                    }
                    if (target.exists()) check(target.delete()) {
                        "Could not replace the previous hand model"
                    }
                    check(temporary.renameTo(target)) {
                        "Could not move the downloaded model into app/src/main/assets"
                    }
                    lastFailure = null
                    return@doLast
                } catch (exception: Exception) {
                    lastFailure = exception
                    logger.warn("Hand model download attempt ${attempt + 1}/3 failed: ${exception.message}")
                } finally {
                    connection?.disconnect()
                }
                if (attempt < 2) Thread.sleep(2_000L * (attempt + 1))
            }
            temporary.delete()
            throw GradleException(
                "Unable to fetch the required MediaPipe model after three attempts. " +
                    "No empty model will be packaged.",
                lastFailure
            )
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(prepareHandLandmarkerModel)
}

android {
    namespace = "com.motionflow.airgesture"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.motionflow.airgesture"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            isDebuggable = true
            applicationIdSuffix = ".debug"
        }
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

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
    testImplementation("junit:junit:4.13.2")
}
