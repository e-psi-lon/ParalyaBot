rootProject.name = "ParalyaBot"

pluginManagement {
	repositories {
		gradlePluginPortal()
		mavenCentral()

		maven("https://snapshots-repo.kordex.dev") {
			mavenContent { snapshotsOnly() }
			content {
				includeGroup("dev.kordex")
				includeGroup("dev.kordex.i18n")
			}
		}
		maven("https://releases-repo.kordex.dev") {
			content {
				includeGroup("dev.kordex")
				includeGroup("dev.kordex.i18n")
			}
		}
	}
	includeBuild("build-logic")
}

dependencyResolutionManagement {
	@Suppress("UnstableApiUsage")
	repositories {
		mavenCentral()

		maven("https://snapshots-repo.kordex.dev") {
			mavenContent { snapshotsOnly() }
			content {
				includeGroup("dev.kordex")
				includeGroup("dev.kordex.data")
				includeGroup("dev.kordex.i18n")
			}
		}
		maven("https://releases-repo.kordex.dev") {
			content {
				includeGroup("dev.kordex")
				includeGroup("dev.kordex.data")
				includeGroup("dev.kordex.i18n")
			}
		}
		maven("https://snapshots.kord.dev") {
			mavenContent { snapshotsOnly() }
			content {
				includeGroup("dev.kord")
				includeGroup("dev.kord.cache")
			}
		}
	}
}
@Suppress("UnstableApiUsage")
gradle.extra["mavenRepoUrls"] = dependencyResolutionManagement.repositories
	.withType<MavenArtifactRepository>()
	.map { it.url.toString().trimEnd('/') }
	.filter { it.startsWith("http") }

// Enable type-safe project accessor
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")


include("deps")
include("common")
include("bot")
include("lg")
include("ai")
include("sta")
