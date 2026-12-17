import java.net.URI
import java.util.Base64
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val explicitUpdateRepository = providers.gradleProperty("lyraUpdateRepository").orNull?.trim()
val updateRepository = explicitUpdateRepository.orEmpty()
require(updateRepository.isEmpty() || updateRepository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) {
    "lyraUpdateRepository must be owner/repository"
}
val updateMetadataKeys = providers.gradleProperty("lyraUpdateMetadataKeys").getOrElse("").trim()
val explicitDistribution = providers.gradleProperty("lyraDistribution").orNull?.trim()
val lyraDistribution = explicitDistribution ?: "source"
require(lyraDistribution in setOf("source", "direct", "play")) {
    "lyraDistribution must be 'source', 'direct', or 'play'"
}
require(lyraDistribution == "direct" || updateRepository.isEmpty()) {
    "GitHub APK update feeds are only valid with lyraDistribution=direct"
}
// REQUEST_INSTALL_PACKAGES is only merged into direct APK builds. Play/source
// builds use a generated copy of the app manifest with that declaration removed.
val sourceManifest = rootProject.file("app/src/main/AndroidManifest.xml")
val distributionManifest = layout.buildDirectory.file("generated/distributionManifest/AndroidManifest.xml").get().asFile
val installerPermission = Regex("\\s*<uses-permission android:name=\"android.permission.REQUEST_INSTALL_PACKAGES\"\\s*/>")
val sourceManifestText = sourceManifest.readText()
check(installerPermission.findAll(sourceManifestText).count() == 1) {
    "Expected exactly one REQUEST_INSTALL_PACKAGES declaration in the app manifest"
}
distributionManifest.parentFile.mkdirs()
distributionManifest.writeText(
    if (lyraDistribution == "direct") sourceManifestText else installerPermission.replace(sourceManifestText, ""),
)
val appVersion = Properties().apply { rootProject.file("version.properties").inputStream().use(::load) }
val lyraVersionName = appVersion.getProperty("versionName")?.trim().orEmpty()
val lyraVersionCode = appVersion.getProperty("versionCode")?.trim()?.toIntOrNull()
    ?: error("version.properties must define a positive integer versionCode")
require(lyraVersionName.matches(Regex("[0-9]+(\\.[0-9]+)*")) && lyraVersionCode > 0) {
    "version.properties must define a numeric versionName and positive versionCode"
}
val statsEndpoint = providers.gradleProperty("lyraStatsEndpoint").getOrElse("")
require(statsEndpoint.isEmpty() || statsEndpoint.matches(Regex("https://[A-Za-z0-9.-]+/api/presence"))) {
    "lyraStatsEndpoint must be empty or an HTTPS /api/presence URL"
}

val explicitLyraEnv = providers.gradleProperty("lyraEnv").orNull?.trim()
val lyraEnv = explicitLyraEnv ?: "dev"
require(lyraEnv == "dev" || lyraEnv == "prod") {
    "lyraEnv must be 'dev' or 'prod'"
}
val isReleaseBuildRequested = gradle.startParameter.taskNames.any {
    it.contains("release", ignoreCase = true)
}
val allowUnsignedReleaseBuild = providers.gradleProperty("lyraAllowUnsignedRelease")
    .getOrElse("false")
    .trim()
    .equals("true", ignoreCase = true)
val localDevProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}
fun isAllowedDevCleartextUrl(rawUrl: String, expectedScheme: String): Boolean {
    val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
    if (!uri.scheme.equals(expectedScheme, ignoreCase = true) || uri.userInfo != null) return false
    val host = uri.host?.lowercase()?.trimStart('[')?.trimEnd(']') ?: return false
    if (host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" || host == "::1") return true
    val parts = host.split('.')
    if (parts.size != 4) return false
    val octets = parts.map { it.toIntOrNull() ?: return false }
    if (octets.any { it !in 0..255 }) return false
    val (a, b) = octets[0] to octets[1]
    return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
}
val lyraApiBaseUrl = providers.gradleProperty("lyraApiBaseUrl")
    .orElse(provider {
        if (lyraEnv == "dev" && !isReleaseBuildRequested) {
            localDevProperties.getProperty("lyraApiBaseUrl")
                ?: localDevProperties.getProperty("lyra.apiBaseUrl")
        } else {
            null
        }
    })
    .getOrElse(if (lyraEnv == "prod" || isReleaseBuildRequested) "" else "http://10.0.2.2:8787")
    .trim()
    .trimEnd('/')
require(
    lyraApiBaseUrl.isEmpty() ||
        lyraApiBaseUrl.startsWith("https://") ||
        (lyraEnv == "dev" && !isReleaseBuildRequested && isAllowedDevCleartextUrl(lyraApiBaseUrl, "http"))
) {
    "lyraApiBaseUrl must use HTTPS (or loopback/emulator/private LAN HTTP in dev)"
}
val lyraJamWsUrl = providers.gradleProperty("lyraJamWsUrl")
    .orElse(provider {
        if (lyraEnv == "dev" && !isReleaseBuildRequested) {
            localDevProperties.getProperty("lyraJamWsUrl")
                ?: localDevProperties.getProperty("lyra.jamWsUrl")
        } else {
            null
        }
    })
    .getOrElse("")
    .trim()
    .trimEnd('/')
require(
    lyraJamWsUrl.isEmpty() ||
        lyraJamWsUrl.startsWith("wss://") ||
        (lyraEnv == "dev" && !isReleaseBuildRequested && isAllowedDevCleartextUrl(lyraJamWsUrl, "ws"))
) {
    "lyraJamWsUrl must use WSS (or loopback/emulator/private LAN WS in dev)"
}

val releaseSigningFile = rootProject.file(".signing/lyra-release.properties")
val releaseSigning = Properties().apply {
    if (releaseSigningFile.isFile) releaseSigningFile.inputStream().use { load(it) }
}
val hasExplicitTestApplicationId = providers.gradleProperty("lyraTestApplicationId").isPresent
val releaseApplicationId = providers.gradleProperty("lyraTestApplicationId")
    .getOrElse("app.lyra.music")

android {
    namespace = "app.lyra.music"
    compileSdk = 37
    sourceSets.getByName("main").manifest.srcFile(distributionManifest)

    defaultConfig {
        // A separate installation keeps the regular account and downloads intact during device tests.
        applicationId = releaseApplicationId
        minSdk = 26
        targetSdk = 36
        versionCode = lyraVersionCode
        versionName = lyraVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // A fork must never offer the upstream APK as an update.
        buildConfigField("String", "UPDATE_REPOSITORY", "\"$updateRepository\"")
        buildConfigField("String", "UPDATE_METADATA_KEYS", "\"${updateMetadataKeys.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "UPDATE_CHANNEL", "\"$lyraDistribution\"")
        buildConfigField("String", "LYRA_STATS_ENDPOINT", "\"$statsEndpoint\"")
        buildConfigField("String", "LYRA_ENV", "\"$lyraEnv\"")
        buildConfigField("String", "LYRA_API_BASE_URL", "\"$lyraApiBaseUrl\"")
        buildConfigField("String", "LYRA_JAM_WS_URL", "\"$lyraJamWsUrl\"")
        buildConfigField("boolean", "FORCE_OFFLINE", project.hasProperty("lyraNoInternet").toString())
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        checkTestSources = false
        ignoreTestSources = true
        checkDependencies = false
        abortOnError = true
        baseline = file("lint-baseline.xml")
    }
    if (releaseSigningFile.isFile) {
        signingConfigs.create("lyraRelease") {
            storeFile = rootProject.file(releaseSigning.getProperty("storeFile"))
            storePassword = releaseSigning.getProperty("storePassword")
            keyAlias = releaseSigning.getProperty("keyAlias")
            keyPassword = releaseSigning.getProperty("keyPassword")
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("lyraRelease")
    }
    // Release downloads: one APK per phone architecture next to the universal one the updater fetches.
    if (project.hasProperty("lyraAbiSplits")) splits.abi {
        isEnable = true
        reset()
        include("arm64-v8a", "armeabi-v7a")
        isUniversalApk = true
    }
    // Offline verification: no socket can open, with no phone setting touched.
    if (project.hasProperty("lyraNoInternet")) sourceSets.getByName("debug").manifest.srcFile("src/noInternet/AndroidManifest.xml")
}

fun isNonLocalProductionEndpoint(rawUrl: String, expectedScheme: String): Boolean {
    if (rawUrl.isEmpty()) return true
    val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
    if (!uri.scheme.equals(expectedScheme, ignoreCase = true) || uri.userInfo != null) return false
    val host = uri.host?.lowercase()?.trimStart('[')?.trimEnd(']') ?: return false
    if (host.isEmpty() || host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" || host == "::1") return false
    val parts = host.split('.')
    if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
        val octets = parts.map { it.toInt() }
        val (a, b) = octets[0] to octets[1]
        if (a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168)) return false
    }
    return true
}

val validateReleaseConfigurationTask = tasks.register("validateReleaseConfiguration") {
    group = "verification"
    description = "Checks LYRA's identity, production environment, distribution, update trust and signing inputs before a release build."
    val configuredNamespace = android.namespace
    val hasNoInternetFlag = project.hasProperty("lyraNoInternet")
    val configuredStoreFile = releaseSigning.getProperty("storeFile")?.trim()?.takeIf { it.isNotEmpty() }?.let { rootProject.file(it) }
    doLast {
        check(!hasExplicitTestApplicationId && releaseApplicationId == "app.lyra.music") {
            "Release applicationId must remain app.lyra.music"
        }
        check(configuredNamespace == "app.lyra.music") {
            "Release namespace must remain app.lyra.music"
        }
        check(explicitLyraEnv == "prod") {
            "Release builds must explicitly set -PlyraEnv=prod (found '${explicitLyraEnv ?: "unset (dev default)"}')"
        }
        check(explicitDistribution in setOf("direct", "play")) {
            "Release builds must explicitly set -PlyraDistribution=direct or play (found '${explicitDistribution ?: "unset (source default)"}')"
        }
        check(lyraVersionCode > 0 && lyraVersionName.isNotBlank()) {
            "A positive release version is required"
        }
        check(sourceManifestText.contains("android:usesCleartextTraffic=\"false\"")) {
            "Release manifest must keep android:usesCleartextTraffic=\"false\""
        }
        check(!hasNoInternetFlag) {
            "Release builds must not set lyraNoInternet"
        }
        check(isNonLocalProductionEndpoint(lyraApiBaseUrl, "https")) {
            "Release lyraApiBaseUrl must be empty or a non-local HTTPS URL without credentials"
        }
        check(isNonLocalProductionEndpoint(lyraJamWsUrl, "wss")) {
            "Release lyraJamWsUrl must be empty or a non-local WSS URL without credentials"
        }
        check(isNonLocalProductionEndpoint(statsEndpoint, "https")) {
            "Release lyraStatsEndpoint must be empty or a non-local HTTPS URL without credentials"
        }

        val generatedManifestText = distributionManifest.readText()
        if (lyraDistribution == "direct") {
            check(installerPermission.containsMatchIn(generatedManifestText)) {
                "Direct distribution release manifest must declare REQUEST_INSTALL_PACKAGES"
            }
            check(updateRepository.isNotEmpty() && updateRepository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) {
                "Direct distribution release builds must explicitly set -PlyraUpdateRepository=owner/repository"
            }
            check(updateMetadataKeys.isNotBlank()) {
                "Direct distribution release builds must explicitly set -PlyraUpdateMetadataKeys"
            }
            val keyEntries = updateMetadataKeys.split(',')
            keyEntries.forEach { rawEntry ->
                val sep = rawEntry.indexOf('=')
                check(sep > 0) { "Malformed trusted update key entry in lyraUpdateMetadataKeys" }
                val keyId = rawEntry.substring(0, sep).trim()
                val encodedKey = rawEntry.substring(sep + 1).trim()
                check(keyId.matches(Regex("[A-Za-z0-9._-]{1,64}"))) {
                    "Invalid trusted update key id '$keyId'"
                }
                val decoded = try {
                    Base64.getDecoder().decode(encodedKey)
                } catch (failure: IllegalArgumentException) {
                    throw IllegalStateException("Malformed Base64 public key for '$keyId'", failure)
                }
                check(decoded.size == 32) {
                    "Trusted update key '$keyId' must be 32 Ed25519 public key bytes (was ${decoded.size})"
                }
            }
        } else {
            check(!installerPermission.containsMatchIn(generatedManifestText)) {
                "Play distribution release manifest must not declare REQUEST_INSTALL_PACKAGES"
            }
            check(updateRepository.isEmpty()) {
                "GitHub APK update feeds are only valid with lyraDistribution=direct"
            }
        }

        if (!allowUnsignedReleaseBuild || releaseSigningFile.isFile) {
            check(releaseSigningFile.isFile) {
                "Release signing properties are missing"
            }
            listOf("storeFile", "storePassword", "keyAlias", "keyPassword").forEach { key ->
                check(!releaseSigning.getProperty(key).isNullOrBlank()) {
                    "Release signing property '$key' is missing"
                }
            }
            check(releaseSigning.getProperty("keyAlias")?.trim() == "lyra") {
                "Release signing keyAlias must be 'lyra'"
            }
            check(configuredStoreFile != null && configuredStoreFile.isFile) {
                "Release keystore is missing"
            }
        }
    }
}

tasks.matching {
    it.name in setOf("preReleaseBuild", "assembleRelease", "bundleRelease", "packageRelease")
}.configureEach {
    dependsOn(validateReleaseConfigurationTask)
}

dependencies {
    // Tink verifies detached Ed25519 metadata signatures on Android API 26+; JCS provides RFC 8785 canonical bytes.
    implementation("com.google.crypto.tink:tink-android:1.24.0")
    implementation("io.github.erdtman:java-json-canonicalization:1.1")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-process:2.9.4")
    implementation("androidx.compose.material3:material3:1.5.0-beta02")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("com.google.protobuf:protobuf-javalite:4.32.1")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    // Add-on streams only: LYRA's own sources stay progressive.
    implementation("androidx.media3:media3-exoplayer-dash:1.11.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("androidx.media3:media3-datasource:1.11.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.1")
    // The lyrics share video: the card over the song, encoded on the device.
    implementation("androidx.media3:media3-transformer:1.11.1")
    implementation("androidx.media3:media3-effect:1.11.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    // UI building blocks.
    implementation("androidx.navigation:navigation-compose:2.9.8")
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("com.google.android.material:material:1.13.0")
    implementation("com.google.android.play:app-update:2.1.0")
    implementation("com.google.android.play:app-update-ktx:2.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.4.0")
    implementation("sh.calvin.reorderable:reorderable:3.1.0")
    implementation("com.github.racra:smooth-corner-rect-android-compose:v1.0.0")
    implementation("com.jakewharton.timber:timber:5.0.1")
    implementation("androidx.mediarouter:mediarouter:1.8.1")
    implementation("com.google.android.gms:play-services-cast-framework:22.1.0")
    implementation("androidx.media3:media3-database:1.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("io.github.raphimc:jump3r:1.0.6")
    implementation("androidx.camera:camera-core:1.5.2")
    implementation("androidx.camera:camera-camera2:1.5.2")
    implementation("androidx.camera:camera-lifecycle:1.5.2")
    implementation("androidx.camera:camera-view:1.5.2")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
