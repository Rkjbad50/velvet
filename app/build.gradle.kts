import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import java.time.Instant
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val catalogs = extensions.getByType<VersionCatalogsExtension>()
val libs = catalogs.named("libs")

val newpipeVersion = libs.findVersion("newpipe").get().requiredVersion
val media3Version = libs.findVersion("media3").get().requiredVersion
val okhttpVersion = libs.findVersion("okhttp").get().requiredVersion
val composeVersion = libs.findVersion("compose-bom").get().requiredVersion
val kotlinVersion = libs.findVersion("kotlin").get().requiredVersion
val compileSdkVer = libs.findVersion("compileSdk").get().requiredVersion.toInt()
val minSdkVer = libs.findVersion("minSdk").get().requiredVersion.toInt()
val targetSdkVer = libs.findVersion("targetSdk").get().requiredVersion.toInt()

val gitCommit = runCatching {
    providers.exec {
        commandLine("git", "rev-parse", "--short", "HEAD")
    }.standardOutput.asText.get().trim()
}.getOrNull()?.takeIf { it.isNotBlank() } ?: "unknown"
val buildTime = runCatching {
    providers.exec {
        commandLine("git", "show", "-s", "--format=%cI", "HEAD")
    }.standardOutput.asText.get().trim()
}.getOrNull()?.takeIf { it.isNotBlank() } ?: "reproducible"

// CI passes the build number so every build installs as an update over the previous one.
val buildNumber = System.getenv("BUILD_NUMBER")?.toIntOrNull() ?: 230
val upstreamBuildNumber = System.getenv("VELVET_UPSTREAM_BUILD")?.toIntOrNull() ?: 230
val keystorePath: String? = System.getenv("VELVET_KEYSTORE")
val releaseUrl = System.getenv("VELVET_RELEASES_URL")
    ?: System.getenv("GITHUB_REPOSITORY")?.let { "https://github.com/$it/releases/latest" }
    ?: "https://github.com/Rkjbad50/velvet/releases/latest"

android {
    namespace = "com.velvet.app"
    compileSdk {
        version = release(compileSdkVer) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = System.getenv("VELVET_APPLICATION_ID")?.takeIf { it.isNotBlank() } ?: "com.velvet.app"
        minSdk = minSdkVer
        targetSdk = targetSdkVer
        versionCode = buildNumber
        versionName = "2.0.4"
        buildConfigField("int", "UPSTREAM_BUILD_NUMBER", upstreamBuildNumber.toString())
        buildConfigField("String", "RELEASES_URL", "\"${releaseUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "GIT_COMMIT", "\"$gitCommit\"")
        buildConfigField("String", "BUILD_TIME", "\"$buildTime\"")
        buildConfigField("String", "NEWPIPE_VERSION", "\"$newpipeVersion\"")
        buildConfigField("String", "MEDIA3_VERSION", "\"$media3Version\"")
        buildConfigField("String", "OKHTTP_VERSION", "\"$okhttpVersion\"")
        buildConfigField("String", "COMPOSE_VERSION", "\"$composeVersion\"")
        buildConfigField("String", "KOTLIN_VERSION", "\"$kotlinVersion\"")
        buildConfigField("int", "COMPILE_SDK_VERSION", compileSdkVer.toString())
        buildConfigField("int", "MIN_SDK_VERSION", minSdkVer.toString())
        buildConfigField("int", "TARGET_SDK_VERSION", targetSdkVer.toString())
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    val localKeystore = rootProject.file("keystore/velvet.jks")
    val keystorePropsFile = rootProject.file("keystore.properties")
    val keystoreProps = Properties().apply {
        if (keystorePropsFile.exists()) {
            keystorePropsFile.inputStream().use { load(it) }
        }
    }
    val resolvedStoreFile = when {
        localKeystore.exists() -> localKeystore
        !keystorePath.isNullOrBlank() && file(keystorePath).exists() -> file(keystorePath)
        else -> null
    }
    val resolvedStorePassword = (System.getenv("VELVET_KEYSTORE_PASSWORD")
        ?: keystoreProps.getProperty("storePassword"))?.takeIf { it.isNotBlank() }
    val resolvedKeyAlias = (System.getenv("VELVET_KEY_ALIAS")
        ?: keystoreProps.getProperty("keyAlias"))?.takeIf { it.isNotBlank() }
    val resolvedKeyPassword = (System.getenv("VELVET_KEY_PASSWORD")
        ?: keystoreProps.getProperty("keyPassword"))?.takeIf { it.isNotBlank() }
    val releaseKeystoreReady = resolvedStoreFile != null &&
        resolvedStorePassword != null &&
        resolvedKeyAlias != null &&
        resolvedKeyPassword != null
    signingConfigs {
        create("release") {
            if (releaseKeystoreReady) {
                storeFile = resolvedStoreFile
                storePassword = resolvedStorePassword
                keyAlias = resolvedKeyAlias
                keyPassword = resolvedKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // R8 makes Compose noticeably smoother; proguard-rules.pro keeps the extractor's reflection working
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Never fall back to debug signing on release builds (Play Protect flags debug-signed release APKs).
            signingConfig = if (releaseKeystoreReady) signingConfigs.getByName("release") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor uses java.time / java.nio APIs missing on older Android
        isCoreLibraryDesugaringEnabled = true
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/README.md",
                "META-INF/CHANGES",
                "META-INF/COPYRIGHT",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }
}

tasks.withType<Test>().configureEach {
    testLogging {
        showStandardStreams = true
        exceptionFormat = TestExceptionFormat.FULL
        events("passed", "failed", "skipped")
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    implementation(libs.findLibrary("newpipe-extractor").get())
    // the extractor's JSON library, same commit it uses; needed to read player responses directly
    implementation(libs.findLibrary("nanojson").get())
    implementation(libs.findLibrary("okhttp").get())

    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")

    implementation(platform(libs.findLibrary("compose-bom").get()))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation(libs.findLibrary("media3-exoplayer").get())
    implementation(libs.findLibrary("media3-session").get())
    implementation(libs.findLibrary("media3-datasource").get())
    implementation(libs.findLibrary("media3-database").get())
    implementation(libs.findLibrary("media3-datasource-okhttp").get())
    // installs the Compose libraries' bundled startup profiles on sideloaded installs
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.palette:palette-ktx:1.1.0")

    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.11.0")

    testImplementation("junit:junit:4.13.2")
}

/**
 * Refuse to build a release APK/bundle without a real, complete release keystore so Play Protect
 * never receives a debug-signed release build silently.
 */
gradle.taskGraph.whenReady {
    val wantsReleaseArtifact = allTasks.any { task ->
        (task.name == "assembleRelease" || task.name == "bundleRelease") && task.project == project
    }
    val releaseSigning = android.signingConfigs.findByName("release")
    val ready = releaseSigning?.storeFile?.exists() == true &&
        !releaseSigning.storePassword.isNullOrBlank() &&
        !releaseSigning.keyAlias.isNullOrBlank() &&
        !releaseSigning.keyPassword.isNullOrBlank()
    if (wantsReleaseArtifact && !ready) {
        throw GradleException(
            """
            Release keystore missing or incomplete — refusing to build a release APK.
            Needed: keystore/velvet.jks and keystore.properties (storePassword, keyAlias, keyPassword)
            or env VELVET_KEYSTORE / VELVET_KEYSTORE_PASSWORD / VELVET_KEY_ALIAS / VELVET_KEY_PASSWORD.
            Signing a release with the debug key makes Play Protect block the APK.
            """.trimIndent(),
        )
    }
}
