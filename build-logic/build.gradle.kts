import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.DependencyHandlerScope
import org.gradle.kotlin.dsl.`kotlin-dsl`

plugins {
	`kotlin-dsl`
}

version = property("module.build-logic.version") as String

repositories {
	gradlePluginPortal()
	mavenCentral()
}

kotlin {
	jvmToolchain(libs.versions.jvm.get().toInt())
}

dependencies {
	implementation(plugin(libs.plugins.kotlin.jvm))
	implementation(plugin(libs.plugins.kover))
	implementation(plugin(libs.plugins.kotlinx.serialization))
	implementation(plugin(libs.plugins.detekt))
	implementation(plugin(libs.plugins.shadow))
	implementation(files(libs.javaClass.superclass.protectionDomain.codeSource.location))
}



@Suppress("UnusedReceiverParameter") // Enforce dependency scope
fun DependencyHandlerScope.plugin(plugin: Provider<PluginDependency>): Provider<String> =
	plugin.map { "${it.pluginId}:${it.pluginId}.gradle.plugin:${it.version}" }