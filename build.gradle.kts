import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

group = "com.desknote"
version = "0.1.2"

repositories {
    maven("https://maven.aliyun.com/repository/public")
    maven("https://maven.aliyun.com/repository/google")
    mavenCentral()
    google()
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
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
            packageVersion = "0.1.2"
            description = "YiyeNote - desktop sticky notes"
            vendor = "YiyeNote"
            windows {
                iconFile.set(project.file("icons/app.ico"))
            }
        }
    }
}
