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
