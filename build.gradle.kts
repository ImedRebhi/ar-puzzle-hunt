plugins {
    id("com.android.application") version "9.4.1" apply false
    // AGP 9 has Kotlin built in; declaring these also pins the Kotlin version SceneView needs.
    id("org.jetbrains.kotlin.jvm") version "2.4.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}
