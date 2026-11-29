plugins {
    alias(libs.plugins.agp.app)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "io.github.dszsu.smapix"
    compileSdk {
        version = release(37) {
            minorApiLevel = 3
        }
    }
    buildToolsVersion = "37.0.0"
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "io.github.dszsu.smapix"
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        ndk {
            abiFilters += setOf("arm64-v8a")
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
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    androidResources {
        noCompress += listOf("zip", "dll")
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            merges += "META-INF/xposed/*"
            excludes += "META-INF/LICENSE*"
            excludes += "META-INF/NOTICE*"
        }
    }

    lint {
        // Target game (Stardew Valley) and Mono runtime only ship arm64-v8a binaries.
        disable += "ChromeOsAbiSupport"
    }
}

val stageManagedAssets = tasks.register<Exec>("stageManagedAssets") {
    group = "build"
    description = "Restores StageAssets NuGet packages, builds SMAPI.LspBootstrap, and stages runtime assets."
    val isWindows = System.getProperty("os.name").lowercase().contains("win")
    val scriptFile = rootProject.file("tools/build_assets.ps1")
    inputs.files(
        fileTree(rootProject.file("managed/SMAPI.LspBootstrap")) {
            include("**/*.cs", "*.csproj")
        },
        fileTree(rootProject.file("managed/AssemblyStore")) {
            include("**/*.cs", "*.csproj")
        },
        fileTree(rootProject.file("managed/SharedLibs")) {
            include("*.dll")
        },
        rootProject.file("tools/StageAssets/StageAssets.csproj"),
        scriptFile
    )
    outputs.file(file("src/main/assets/bcl.zip"))
    outputs.dir(file("src/main/assets/bootstrap"))
    outputs.file(file("src/main/assets/native/arm64-v8a/libSkiaSharp.so"))

    workingDir = rootProject.projectDir
    if (isWindows) {
        commandLine("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", scriptFile.absolutePath)
    } else {
        commandLine("pwsh", "-NoProfile", "-File", scriptFile.absolutePath)
    }
}

tasks.named("preBuild").configure {
    dependsOn(stageManagedAssets)
}

dependencies {
    compileOnly(libs.libxposed.api)
    implementation(libs.libxposed.service)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlin.stdlib)
    implementation(libs.activity.compose)
    implementation(libs.compose.runtime)
    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.hiddenapibypass)
    testImplementation(libs.junit)
}
