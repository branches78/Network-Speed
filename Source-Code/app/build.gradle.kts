plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.branches78.openspeedtest"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.branches78.openspeedtest"
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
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

// Copia la interfaz web (Source-Code/web: index.html + assets/) dentro del APK, en assets/web/.
// Así la app usa siempre la misma versión de la web que el resto del proyecto, sin duplicar archivos.
// Se excluyen "downloading" (30 MB) y "upload": el servidor embebido los genera en memoria.
val webDir = rootProject.projectDir.resolve("web")
val syncWebAssets by tasks.registering(Sync::class) {
    from(webDir) {
        include("index.html", "hosted.html")
        include("assets/**")
        exclude("**/*.eot", "**/*.ttf", "**/*.svg.gz")
    }
    from(rootProject.projectDir.parentFile) { include("License.md") }
    into(layout.buildDirectory.dir("generated/webAssets/web"))
}

tasks.named("preBuild") { dependsOn(syncWebAssets) }

// Cada APK compilado se copia a <repo>/Releases con un nombre claro:
//   Releases/Debug Releases/OpenSpeedTest-<versión>-debug.apk
//   Releases/APK Releases/OpenSpeedTest-<versión>-release.apk
val appVersion = android.defaultConfig.versionName
mapOf("debug" to "Debug Releases", "release" to "APK Releases").forEach { (type, folder) ->
    val cap = type.replaceFirstChar { it.uppercase() }
    val copyApk = tasks.register<Copy>("copy${cap}ApkToReleases") {
        from(layout.buildDirectory.dir("outputs/apk/$type")) {
            include("*.apk")
            rename { "OpenSpeedTest-$appVersion-$type.apk" }
        }
        into(rootProject.projectDir.parentFile.resolve("Releases/$folder"))
    }
    tasks.matching { it.name == "assemble$cap" }.configureEach { finalizedBy(copyApk) }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// Las pruebas leen la web directamente desde Source-Code/web.
tasks.withType<Test>().configureEach {
    systemProperty("webRoot", webDir.absolutePath)
}
