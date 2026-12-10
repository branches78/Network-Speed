import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystoreFile = rootProject.file("keystore.properties")
val keystoreProps = keystoreFile.takeIf { it.exists() }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }
}

android {
    namespace = "com.networkspeed.net"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.networkspeed.net"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "1.1.0"
    }

    buildFeatures {
        resValues = true
    }

    // Release signing: the keystore details are in keystore.properties (project root)
    // (not in git). See README.md, "Building" section.
    signingConfigs {
        if (keystoreProps != null) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // The debug build installs next to the release: different package and name.
        debug {
            applicationIdSuffix = ".debug"
            resValue("string", "app_name", "Network Speed Debug")
        }
        release {
            resValue("string", "app_name", "Network Speed")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            if (keystoreProps != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/webAssets"))
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Copies the web UI (web/: index.html + assets/) into the APK, under assets/web/.
// This way the app always uses the same web version as the rest of the project, without duplicate files.
// "downloading" (30 MB) and "upload" are excluded: the embedded server generates them in memory.
val webDir = rootProject.projectDir.resolve("web")
val syncWebAssets by tasks.registering(Sync::class) {
    from(webDir) {
        include("index.html", "hosted.html")
        include("assets/**")
        exclude("**/*.eot", "**/*.ttf", "**/*.svg.gz")
    }
    from(rootProject.projectDir) { include("License.md") }
    into(layout.buildDirectory.dir("generated/webAssets/web"))
}

tasks.named("preBuild") { dependsOn(syncWebAssets) }

// Every built APK is copied to the Releases folder next to the project (outside the repository) with a clear name:
//   Releases/Debug Releases/NetworkSpeed-<version>-debug.apk
//   Releases/APK Releases/NetworkSpeed-<version>-release.apk
val appVersion = android.defaultConfig.versionName
mapOf("debug" to "Debug Releases", "release" to "APK Releases").forEach { (type, folder) ->
    val cap = type.replaceFirstChar { it.uppercase() }
    val copyApk = tasks.register<Copy>("copy${cap}ApkToReleases") {
        from(layout.buildDirectory.dir("outputs/apk/$type")) {
            include("*.apk")
            rename { "NetworkSpeed-$appVersion-$type.apk" }
        }
        into(rootProject.projectDir.parentFile.resolve("Releases/$folder"))
    }
    tasks.matching { it.name == "assemble$cap" }.configureEach { finalizedBy(copyApk) }
}

// Without keystore.properties the release would be unsigned (it can't be installed): better to fail with a clear message.
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doFirst {
        if (keystoreProps == null) throw GradleException(
            "Missing ${keystoreFile.path}: the release build needs the keystore to be signed (see README.md)."
        )
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// The tests read the web UI directly from web/.
tasks.withType<Test>().configureEach {
    systemProperty("webRoot", webDir.absolutePath)
}
