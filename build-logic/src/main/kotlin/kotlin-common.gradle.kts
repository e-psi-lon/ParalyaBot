import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.withType
import org.gradle.accessors.dm.LibrariesForLibs

plugins {
	kotlin("jvm")
	id("org.jetbrains.kotlinx.kover")
}
val libs = the<LibrariesForLibs>()


kotlin {
	jvmToolchain(libs.versions.jvm.get().toInt())
	compilerOptions {
		// Kotlin 2.4 will allow to remove these two compiler flags
		freeCompilerArgs.addAll("-Xcontext-parameters", "-Xallow-reified-type-in-catch")
	}
}
dependencies {
	compileOnly(kotlin("stdlib"))
}

tasks.withType<Test> {
	useJUnitPlatform()
}


tasks.register("nixDownloadDepsFixed") {
	description = "A fixed version of the task used by Nixpkgs to forcefully download dependencies."
	inputs.files(provider {
		configurations.filter { it.isCanBeResolved }.map { it.incoming.files } + buildscript.configurations.filter { it.isCanBeResolved }.map { it.resolve() }
	})
	doLast {}
}
