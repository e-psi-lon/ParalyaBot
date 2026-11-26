import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar.Companion.shadowJar
import org.gradle.accessors.dm.LibrariesForLibs

plugins {
	id("kotlin-module")
}
val libs = the<LibrariesForLibs>()

pluginManager.apply(libs.plugins.shadow.get().pluginId)

group = "fr.paralya.bot"
version = providers.gradleProperty("plugin.${project.name}.version").get()

dependencies {
	compileOnly(project(":common"))
}

tasks.shadowJar {
	dependsOn("generatePluginMetadata")
	from(layout.buildDirectory.file("generated/plugin.properties"))
	archiveBaseName.set(project.name)
	archiveClassifier.set("")
	archiveVersion.set(version as String)
	isPreserveFileTimestamps = false
	isReproducibleFileOrder = true
}