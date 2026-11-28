import org.gradle.accessors.dm.LibrariesForLibs
import org.gradle.kotlin.dsl.exclude
import org.gradle.kotlin.dsl.the

plugins {
    id("kotlin-common")
}

val libs = the<LibrariesForLibs>()

pluginManager.apply {
    apply(libs.plugins.kotlinx.serialization.get().pluginId)
    apply(libs.plugins.detekt.get().pluginId)
}
val excludedDependencies = listOf(
    "net.fellbaum" to "jemoji",
    "commons-validator" to "commons-validator",
    // Kept until KordEx abstracts it away
    // "io.sentry" to "sentry"
)

configurations.configureEach {
    excludedDependencies.forEach { (group, module) ->
        exclude(group = group, module = module)
    }

    resolutionStrategy.dependencySubstitution {
        val kordexLibraries = listOf(
            libs.kordex.annotations,
            libs.kordex.token.parser
        )

        kordexLibraries.forEach { dependency ->
            val module = dependency.get().module

            substitute(module("${module.group}:${module.name}"))
                .using(module("${module.group}:${module.name}:${dependency.get().versionConstraint.requiredVersion}"))
        }

        val kordexDataApi = libs.kordex.data.api
        kordexDataApi.get().module.let { module ->
            substitute(module("${module.group}:${module.name}"))
                .using(
                    module(
                        "${module.group}:${module.name}:${kordexDataApi.get().versionConstraint.requiredVersion}"
                    )
                )
        }

        val kordModules = listOf(
            libs.kord.core,
            libs.kord.voice,
            libs.kord.common,
            libs.kord.gateway,
            libs.kord.rest,
        )

        kordModules.forEach { dependency ->
            val module = dependency.get().module
            val coordinates = "${module.group}:${module.name}"
            val version = dependency.get().versionConstraint.requiredVersion

            listOf(coordinates, "$coordinates-jvm").forEach { coordinate ->
                substitute(module(coordinate))
                    .using(module("$coordinate:$version"))
            }
        }
    }
}