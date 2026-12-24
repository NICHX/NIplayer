plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.nichx.niplayer.storage"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    testOptions {
        unitTests {
            // 单元测试中未被 mock 的 android.jar 方法返回默认值而非抛 "not mocked"。
            // DownloadManager 等类会接触 Context，测试通过 MockK 提供其行为，
            // 该开关用于兜住其余间接触碰的框架方法。
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.documentfile)
    // MediaFileTypes：音频扩展名判断（DownloadManager 不再本地复制一份扩展名表）
    implementation(project(":core:common"))

    // 模块依赖
    // implementation：MediaLibraryEntity 是 :core:storage 的内部实现细节（协议配置来源），
    // 不应经 api 传递暴露给 :player:kernel 等不依赖 Room 的模块。
    // 需要实体类型的模块（feature / thumbnail / app）各自声明 :core:database 依赖；
    // 内核读取存储源 ID 改用 Storage.libraryId。
    implementation(project(":core:database"))
    // VideoScanner 读取 VideoExtensionSettings 判断视频扩展名
    implementation(project(":core:datastore"))
    // 共享 :core:network 的 OkHttpClient（WebDavStorage 注入）
    // :core:network 原先在此声明但**全模块零引用**（OkHttpClient 类型来自下面的 libs.okhttp，
    // 而 Hilt 的 OkHttpClient 绑定由 :app 组合根消费）。A5 同类清理，2026-09-21。

    // 协议实现依赖（SMB 协议客户端 codelibs/jcifs，WebDAV 使用 OkHttp 原生实现）
    implementation(libs.jcifs) {
        exclude(group = "jakarta.servlet")
        exclude(group = "jakarta.annotation")
    }
    // jcifs 的 NTLM 认证（MD4）、SMB3 加密（AES-CCM/AES-CMAC）依赖完整版 BouncyCastle：
    // Android 系统内置的 BC 是裁剪版（无 MD4），且 R8 会裁剪传递依赖的 bcprov 类，
    // 此处显式引入并配合 proguard 规则完整保留 org.bouncycastle.**，否则 SMB 连接在
    // 认证阶段抛 NoSuchAlgorithmException: MD4 / AESCMAC。
    implementation(libs.bcprov) {
        exclude(group = "org.bouncycastle", module = "bcutil")
        exclude(group = "org.bouncycastle", module = "bcpkix")
    }
    runtimeOnly(libs.slf4j.nop)

    // OkHttp API（WebDavStorage 直接构造 Request / Interceptor）
    implementation(libs.okhttp)

    // media3 DataSource：实现 StorageDataSource，让 SMB 等非 HTTP 协议接入 media3 播放
    // 通过自定义 DataSource 直读，替代本地代理转发
    // media3-datasource 将 media3-common 列为 runtime scope，需额外引入 media3-common
    // 才能在编译期访问 DataReader / C 等类型
    implementation(libs.media3.common)
    implementation(libs.media3.datasource)

    // Hilt：提供 StorageFactory 注入
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // Coroutines（suspend 函数）
    implementation(libs.kotlinx.coroutines.android)

    // Test
    testImplementation(libs.junit)
    // 协程测试：TestScope / runTest（E1 修复 —— 此前本模块无协程测试依赖）
    testImplementation(libs.kotlinx.coroutines.test)
    // MockK：Context（抽象类）与 StorageFactory（final 类）无法用简单 fake 替代
    testImplementation(libs.mockk)
}
