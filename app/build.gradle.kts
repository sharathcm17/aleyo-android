import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Firefox's engine. Newer versions: https://maven.mozilla.org/?prefix=maven2/org/mozilla/geckoview/
val gecko = "162.0.20261214154921"

// Nearly every phone is arm64-v8a. Others: -Pabi=armeabi-v7a or -Pabi=x86_64
val abi = providers.gradleProperty("abi").getOrElse("arm64-v8a")

android {
    namespace = "app.aleyo"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = "29.0.14206865"
    defaultConfig {
        // The id from when the app was called Fernway. With a new one, phones would
        // treat Aleyo as another app, without the tabs and bookmarks of the old one.
        applicationId = "app.fernway"
        minSdk = 29
        targetSdk = 36
        versionCode = providers.gradleProperty("build").getOrElse("1").toInt()
        versionName = "0.3.$versionCode"
        ndk { abiFilters += abi }
    }
    // The key made for Fernway, or updates would be refused. GitHub supplies it as a secret; see README. Without it a throwaway key is used.
    val key = System.getenv("ALEYO_KEY_FILE")
    signingConfigs {
        if (key != null) create("own") {
            storeFile = file(key)
            storePassword = "fernway"
            keyAlias = "fernway"
            keyPassword = "fernway"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("own") ?: signingConfigs.getByName("debug")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isReturnDefaultValues = true }
    // Compressed engine files: less than half the download.
    packaging {
        jniLibs.useLegacyPackaging = true
        // Only Firefox's own crash reports and statistics use this.
        jniLibs.excludes += "**/libcrashtools.so"
    }
    lint { abortOnError = true }
}

/** Compiles the Rust download engines in rust/ for the phone. */
abstract class CargoBuild @Inject constructor(private val run: ExecOperations) : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Input abstract val abi: Property<String>
    @get:Input abstract val optimised: Property<Boolean>
    @get:Internal abstract val ndk: DirectoryProperty
    @get:Internal abstract val crate: DirectoryProperty
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction
    fun build() {
        val (target, clang) = when (val a = abi.get()) {
            "arm64-v8a" -> "aarch64-linux-android" to "aarch64-linux-android"
            "armeabi-v7a" -> "armv7-linux-androideabi" to "armv7a-linux-androideabi"
            "x86_64" -> "x86_64-linux-android" to "x86_64-linux-android"
            else -> throw GradleException("Aleyo is not built for $a")
        }
        val tools = ndk.get().asFile.resolve("toolchains/llvm/prebuilt").listFiles()!!.first()
        val cc = tools.resolve("bin/${clang}29-clang").path
        val name = target.replace('-', '_')
        run.exec {
            workingDir = crate.get().asFile
            environment("CARGO_TARGET_${name.uppercase()}_LINKER", cc)
            environment("CC_$name", cc)
            environment("CXX_$name", "$cc++")
            environment("AR_$name", tools.resolve("bin/llvm-ar").path)
            environment("BINDGEN_EXTRA_CLANG_ARGS_$name", "--sysroot=" + tools.resolve("sysroot").path)
            environment("LIBCLANG_PATH", tools.resolve("lib").path)
            environment("ANDROID_NDK_ROOT", ndk.get().asFile.path)
            environment("ANDROID_NDK_HOME", ndk.get().asFile.path)
            commandLine(listOf("cargo", "build", "--locked", "--lib", "--target", target) + if (optimised.get()) listOf("--release") else emptyList())
        }
        val made = crate.get().file("target/$target/${if (optimised.get()) "release" else "debug"}/libaleyo_core.so").asFile
        made.copyTo(out.get().file(abi.get() + "/libaleyo_core.so").asFile, overwrite = true)
    }
}

val processor = abi
androidComponents {
    onVariants { variant ->
        val cargo = tasks.register<CargoBuild>("cargo" + variant.name.replaceFirstChar(Char::uppercase)) {
            crate = rootProject.layout.projectDirectory.dir("rust")
            sources.from(rootProject.fileTree("rust") { exclude("target") })
            abi = processor
            optimised = variant.buildType == "release"
            ndk = androidComponents.sdkComponents.ndkDirectory
        }
        variant.sources.jniLibs?.addGeneratedSourceDirectory(cargo, CargoBuild::out)
    }
}

dependencies {
    // The Kotlin half of the rustls-platform-verifier crate: lets the Rust
    // engines check sites with the phone's own list of trusted certificates.
    implementation(files("libs/rustls-platform-verifier-0.2.0.aar"))
    implementation("org.mozilla.geckoview:geckoview-$abi:$gecko")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
