import org.xml.sax.SAXException
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException


idea.module.excludeDirs.addAll(
	listOf(".direnv", ".goroot", ".jdk", "container").map(::file)
)

tasks.register("checkSnapshotVersions") {
	group = "verification"
	description = "Reports pinned snapshots that have a newer build"
	val pinnedPattern = Regex("""^(.+)-(\d{8}\.\d{6})-(\d+)$""")
	val catalog = versionCatalogs.named("libs")
	@Suppress("UNCHECKED_CAST")
	val repoUrls = gradle.extra["mavenRepoUrls"] as List<String>
	val snapshotDependencies = catalog.libraryAliases.mapNotNull { alias ->
		val dependency = catalog.findLibrary(alias).get().get()
		val version = dependency.versionConstraint.requiredVersion
		val match = pinnedPattern.matchEntire(version) ?: return@mapNotNull null
		Triple(
			alias,
			Triple(dependency.module.group, dependency.module.name, version),
			match.groupValues[1],
		)
	}

	doLast {
		val client = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(15))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build()
		var updatesAvailable = 0
		var checksUnavailable = 0
		snapshotDependencies.forEach { (alias, module, baseVersion) ->
			val (group, artifact, pinned) = module
			val metadataUrls = repoUrls.map { repoUrl ->
				"$repoUrl/${group.replace('.', '/')}/$artifact/$baseVersion-SNAPSHOT/maven-metadata.xml"
			}
			println("== $alias ==")
			println("  pinned: $pinned")

			var latest: String? = null
			val checkProblems = mutableListOf<String>()
			metadataUrls.forEach { metadataUrl ->
				if (latest != null) return@forEach
				println("  fetching: $metadataUrl")
				try {
					val request = HttpRequest.newBuilder(URI.create(metadataUrl))
						.timeout(Duration.ofSeconds(15))
						.GET()
						.build()
					val response = client.send(request, HttpResponse.BodyHandlers.ofString())
					if (response.statusCode() !in 200..299) {
						checkProblems += "HTTP ${response.statusCode()}"
						return@forEach
					}

					@Suppress("HttpUrlsUsage") // They are identifiers not endpoints
					val factory = DocumentBuilderFactory.newInstance().apply {
						setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
						setFeature("http://xml.org/sax/features/external-general-entities", false)
						setFeature("http://xml.org/sax/features/external-parameter-entities", false)
						isXIncludeAware = false
						isExpandEntityReferences = false
					}
					val document = factory.newDocumentBuilder().parse(response.body().byteInputStream())
					val snapshot = document.getElementsByTagName("snapshot").item(0) as? org.w3c.dom.Element
					val timestamp = snapshot?.getElementsByTagName("timestamp")?.item(0)?.textContent?.trim()
					val buildNumber = snapshot?.getElementsByTagName("buildNumber")?.item(0)?.textContent?.trim()
					if (!timestamp.isNullOrBlank() && !buildNumber.isNullOrBlank()) {
						latest = "$baseVersion-$timestamp-$buildNumber"
					} else {
						checkProblems += "metadata has no snapshot timestamp/build number"
					}
				} catch (e: IOException) {
					checkProblems += e.message ?: e.javaClass.simpleName
				} catch (e: ParserConfigurationException) {
					checkProblems += "couldn't configure metadata parser: ${e.message}"
				} catch (e: SAXException) {
					checkProblems += "couldn't parse metadata: ${e.message}"
				} catch (_: InterruptedException) {
					Thread.currentThread().interrupt()
					checkProblems += "fetch interrupted"
					return@forEach
				}
			}

			when {
				latest == pinned -> println("  -> UP TO DATE")
				latest != null -> {
					println("  -> DIFFERENT BUILD AVAILABLE: $latest")
					updatesAvailable++
				}
				else -> {
					println("  -> COULD NOT CHECK")
					checkProblems.forEach { println("     - $it") }
					checksUnavailable++
				}
			}
			println()
		}

		println("Snapshot check summary: $updatesAvailable different build(s) available; $checksUnavailable could not be checked.")
	}
}

plugins {
	idea
	id("kotlin-common")
	alias(libs.plugins.kotlinx.serialization) apply false
	alias(libs.plugins.detekt) apply false
}
