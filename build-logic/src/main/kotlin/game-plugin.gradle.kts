plugins {
	id("kotlin-module")
}

group = "fr.paralya.bot"
version = providers.gradleProperty("plugin.${project.name}.version").get()

dependencies {
	compileOnly(project(":common"))
}
