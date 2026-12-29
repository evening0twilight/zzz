plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.chaquo.python")
}

android {
    namespace = "com.zzz.auctionhelper"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.zzz.auctionhelper"
        minSdk = 26
        targetSdk = 34
        versionCode = 7
        versionName = "3.4"
        ndk { abiFilters += "arm64-v8a" }
    }

    sourceSets["main"].jniLibs.srcDir("../.mobile-deps/jni")
    sourceSets["main"].assets.srcDir("../.mobile-deps/notices")
    sourceSets["main"].assets.srcDir("../.mobile-deps/models")

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
}

chaquopy {
    defaultConfig {
        version = "3.12"
        pip {
            install("numpy==1.26.2")
            install("pillow==11.0.0")
        }
        extractPackages("auction_advisor", "assets")
    }
    sourceSets["main"].srcDir("../.mobile-deps/python")
}

val verifyMobileDependencies by tasks.registering {
    doLast {
        for (asset in listOf("python/auction_advisor/pipeline.py", "python/assets/strategies/exact_calc.json",
                            "models/ch_PP-OCRv4_rec_infer.onnx", "jni/arm64-v8a/libhighs.so", "notices/LICENSE.txt")) {
            check(rootProject.file(".mobile-deps/$asset").isFile) {
                "Missing $asset. Run scripts/prepare_pc.py and scripts/build_highs.sh before building."
            }
        }
    }
}
tasks.named("preBuild").configure { dependsOn(verifyMobileDependencies) }
