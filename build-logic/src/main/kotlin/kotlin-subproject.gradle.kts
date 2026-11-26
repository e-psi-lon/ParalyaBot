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
    excludedDependencies.forEach { (group, module) -> exclude(group = group, module = module) }

    resolutionStrategy.dependencySubstitution {
        listOf("annotations", "token-parser").forEach {
            substitute(module("dev.kordex:$it"))
                .using(module("dev.kordex:$it:${libs.versions.kordex.library.get()}"))
        }
        substitute(module("dev.kordex.data:api"))
            .using(module("dev.kordex.data:api:${libs.versions.kordex.data.api.get()}"))

        mapOf(
            "kord-core" to libs.versions.kord.core,
            "kord-voice" to libs.versions.kord.voice,
            "kord-common" to libs.versions.kord.common,
            "kord-gateway" to libs.versions.kord.gateway,
            "kord-rest" to libs.versions.kord.rest,
        ).forEach { (artifact, version) ->
            listOf(artifact, "$artifact-jvm").forEach { coordinate ->
                substitute(module("dev.kord:$coordinate"))
                    .using(module("dev.kord:$coordinate:${version.get()}"))
            }
        }
    }
}