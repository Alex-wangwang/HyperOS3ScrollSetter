plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.blizzard225.wallpapersetter"
    // libxposed service/interface 102.0.0 的 AAR 元数据要求 compileSdk>=37；
    // 本机安装的是小版本平台 android-37.0，须配 compileSdkMinor
    compileSdk = 37
    compileSdkMinor = 0
    applicationVariants.all {
        val variant = buildType.name
        outputs.all {
            val output = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl

            output.outputFileName =
                "WallpaperSetter_v${versionName}_API102_$variant.apk"
        }
    }

    defaultConfig {
        applicationId = "com.blizzard225.wallpapersetter"
        minSdk = 35
        targetSdk = 37
        versionCode = 11001
        versionName = "1.10.1-beta.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.google.android.material:material:1.13.0")
    implementation("androidx.coordinatorlayout:coordinatorlayout:1.3.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // 现代 libxposed API（compileOnly：运行时由框架注入实现）
    compileOnly("io.github.libxposed:api:102.0.0")
    // 模块 app 与框架通信（激活检测/远程配置；自带 XposedProvider，manifest merger 自动合并）
    implementation("io.github.libxposed:service:102.0.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
}
