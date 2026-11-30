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
        versionCode = 1
        versionName = "1.0.0"
    }

    buildFeatures {
        resValues = true
    }

    // Firma del release: los datos de la keystore están en Source-Code/keystore.properties
    // (fuera de git). Ver README.md, sección "Compilar".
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
        // La versión de prueba se instala junto al release: otro paquete y otro nombre.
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
//   Releases/Debug Releases/NetworkSpeed-<versión>-debug.apk
//   Releases/APK Releases/NetworkSpeed-<versión>-release.apk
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

// Sin keystore.properties el release saldría sin firmar (no se puede instalar): mejor fallar con un aviso claro.
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doFirst {
        if (keystoreProps == null) throw GradleException(
            "Falta ${keystoreFile.path}: el release necesita la keystore para firmarse (ver README.md)."
        )
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// Las pruebas leen la web directamente desde Source-Code/web.
tasks.withType<Test>().configureEach {
    systemProperty("webRoot", webDir.absolutePath)
}
