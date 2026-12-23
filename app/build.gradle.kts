plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.chunse.zhihuadskipper"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.chunse.zhihuadskipper"
        // libxposed API 要求的最低版本；同时 PackageReadyParam 的部分
        // 能力标注了 RequiresApi(Q)=29，26 是安全下限
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.0.1"
    }

    buildTypes {
        debug {
            // 也开混淆压缩：模块本身只有几个类，kotlin-stdlib 里绝大部分用不到。
            // R8 裁完 APK 约 45KB。入口类由 proguard-rules.pro 里的
            // -adaptresourcefilecontents 自动改写 java_init.list 保住。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // libxposed API 102：编译期可见，运行期由 LSPosed 框架提供，不进 APK
    compileOnly("io.github.libxposed:api:102.0.0")
    // api 的源码里用了 @NonNull/@Nullable 注解，POM 未声明传递依赖，需手动补
    compileOnly("androidx.annotation:annotation:1.9.1")

    // 刻意不引入任何 androidx UI / material 依赖：
    // 模块逻辑只有几个类，设置界面用原生控件 + framework 主题就够。
    // 引 appcompat + material 会让 APK 从 ~45KB 膨胀到 5MB+，
    // 而这些类在 hook 进程里几乎用不到。
}
