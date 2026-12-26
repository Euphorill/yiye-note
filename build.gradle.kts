import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

group = "com.desknote"
version = "0.1.3"

repositories {
    maven("https://maven.aliyun.com/repository/public")
    maven("https://maven.aliyun.com/repository/google")
    mavenCentral()
    google()
}

dependencies {
    // 界面只用到 material3 的 Text；desktop 默认带入的 material2（material/material-desktop）没有被引用，排除以减小体积。
    implementation(compose.desktop.currentOs) {
        exclude(group = "org.jetbrains.compose.material", module = "material")
        exclude(group = "org.jetbrains.compose.material", module = "material-desktop")
    }
    // material3 的图标（material-icons-core）与日期库（kotlinx-datetime，仅 DatePicker/TimePicker 日历模型使用）不会被加载，排除；
    // material-ripple 仅约 74 KB 且与点击指示相关，保留。
    implementation(compose.material3) {
        exclude(group = "org.jetbrains.compose.material", module = "material-icons-core")
        exclude(group = "org.jetbrains.compose.material", module = "material-icons-core-desktop")
        exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-datetime")
        exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-datetime-jvm")
    }
    implementation("net.java.dev.jna:jna-platform:5.14.0")
    implementation("com.google.code.gson:gson:2.11.0")
    // 纯函数单元测试（不依赖真实桌面）
    testImplementation("junit:junit:4.13.2")
}

kotlin {
    jvmToolchain(21)
}

compose.desktop {
    application {
        mainClass = "com.desknote.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            // 局域网接口使用 com.sun.net.httpserver，需显式打进精简运行时
            modules("jdk.httpserver")
            packageName = "YiyeNote"
            packageVersion = "0.1.3"
            description = "YiyeNote - desktop sticky notes"
            vendor = "YiyeNote"
            windows {
                iconFile.set(project.file("icons/app.ico"))
            }
        }
    }
}

// Compose Gradle 插件 1.7.3 没有在 nativeDistributions 中暴露 jlink 选项，这里在其配置完成后调整内部的 createRuntimeImage 任务：
// 1) 压缩级别设为 CONSTANT_STRING_SHARING（jlink --compress=1，常量字符串共享）：runtime/lib/modules 由 51.08 MB 降到 32.74 MB，
//    安装后目录少约 18 MB；它只是去掉 class 间的重复字符串，NSIS 的 LZMA 还能继续压缩，安装包体积基本不变。
//    （实测 --compress=2/zip-6 可让安装后目录再小 9 MB，但安装包会从 46 MB 涨到 58 MB，因此不用；数据见 docs/perf-report.md）
// 2) 从模块列表移除插件默认带的 jdk.crypto.ec：局域网接口是明文 HTTP，应用与依赖都不使用 EC/TLS、证书或密钥库，
//    SecureRandom 属于 java.base；去掉后运行时再少约 0.24 MB。java.datatransfer / java.xml / java.prefs 会由 java.desktop 自动带入。
// 放在 afterEvaluate 中，确保在 Compose 插件自己配置完 createRuntimeImage 之后再覆盖其属性。
afterEvaluate {
    tasks.matching { it.name == "createRuntimeImage" }.configureEach {
        val levelProp = javaClass.methods
            .firstOrNull { it.name.startsWith("getCompressionLevel") }
            ?.invoke(this)
        check(levelProp is Property<*>) {
            "未找到 Compose 插件 createRuntimeImage 任务的压缩级别属性，请同步更新 build.gradle.kts 中的运行时裁剪配置"
        }
        val levelClass = Class.forName(
            "org.jetbrains.compose.desktop.application.internal.RuntimeCompressionLevel",
            true,
            javaClass.classLoader
        )
        val level = levelClass.enumConstants.first { (it as Enum<*>).name == "CONSTANT_STRING_SHARING" }
        @Suppress("UNCHECKED_CAST")
        (levelProp as Property<Any>).set(level)

        @Suppress("UNCHECKED_CAST")
        val modulesProp = javaClass.methods.first { it.name == "getModules" }.invoke(this) as ListProperty<String>
        modulesProp.set(modulesProp.get().filterNot { it == "jdk.crypto.ec" })
    }
}
