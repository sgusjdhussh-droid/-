import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile
plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

val model = rootProject.layout.buildDirectory.file("hand_landmarker.task")
val modelAssets = layout.buildDirectory.dir("generated/model-assets")
val prepareModels by tasks.registering {
    outputs.dir(modelAssets)
    doLast {
        val file = model.get().asFile
        if (!file.exists()) {
            file.parentFile.mkdirs()
            URI("https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task").toURL().openStream().use { input -> file.outputStream().use { input.copyTo(it) } }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        check(digest == "fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1") { "Invalid hand model" }
        val dest = modelAssets.get().asFile.apply { mkdirs() }
        ZipFile(file).use { zip ->
            listOf("hand_detector.tflite", "hand_landmarks_detector.tflite").forEach { name ->
                zip.getInputStream(zip.getEntry(name)).use { input -> dest.resolve(name).outputStream().use { input.copyTo(it) } }
            }
        }
    }
}
android {
    namespace = "app.ishara.demo"
    compileSdk = 35
    defaultConfig { applicationId = "app.ishara.demo"; minSdk = 28; targetSdk = 35; versionCode = 12; versionName = "2.1" }
    sourceSets["main"].apply {
        java.srcDir("../../app/src/main/java")
        java.include("**/Gestures.kt", "**/CameraTiming.kt", "**/HandVision.kt", "**/HandTracker.kt", "**/FrontCamera.kt", "**/CameraDemoActivity.kt", "**/VolumeGate.kt", "**/MediaGate.kt", "**/MediaTrackingService.kt")
        assets.srcDir(modelAssets)
    }
    androidResources { noCompress += "tflite" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
tasks.named("preBuild").configure { dependsOn(prepareModels) }
dependencies {
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
    testImplementation("junit:junit:4.13.2")
}
