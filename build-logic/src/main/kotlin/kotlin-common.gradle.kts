import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.withType
import org.gradle.accessors.dm.LibrariesForLibs

val libs = the<LibrariesForLibs>()

plugins {
	kotlin("jvm")
}

pluginManager.apply(libs.plugins.kover.get().pluginId)


kotlin {
	jvmToolchain(libs.versions.jvm.get().toInt())
	compilerOptions {
		freeCompilerArgs.addAll("-Xexplicit-context-arguments", "-Xcollection-literals", "-Xintrinsic-const-evaluation")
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
