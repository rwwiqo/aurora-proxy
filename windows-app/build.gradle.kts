import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

group = "com.aurora.proxy"
version = "0.3.1"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("org.json:json:20240303")
}

compose.desktop {
    application {
        mainClass = "com.aurora.proxy.MainKt"

        jvmArgs(
            "-XX:+UseSerialGC",
            "-Xms8m",
            "-Xmx96m",
            "-XX:MaxMetaspaceSize=80m",
            "-XX:CompressedClassSpaceSize=32m",
            "-XX:ReservedCodeCacheSize=24m",
            "-XX:TieredStopAtLevel=1",
            "-XX:MinHeapFreeRatio=10",
            "-XX:MaxHeapFreeRatio=20",
            "-Xss256k",
            "-Dskiko.vsync.enabled=true"
        )

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "Aurora Proxy"
            packageVersion = "0.3.1"
            description = "Aurora Proxy — VPN & Proxy Client"
            vendor = "Aurora"

            windows {
                menuGroup = "Aurora Proxy"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "b8e3e6f2-4a91-4d7f-9c12-8a5e3f10b4d1"
                iconFile.set(project.file("src/main/resources/aurora-proxy.ico"))
            }
        }
    }
}
