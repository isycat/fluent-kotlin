// Shared publishing setup: repo.isycat.com (public) and repo.isycat.com/private, both authenticated with
// ISYCAT_REPO_MASTER_TOKEN as a bearer header. Applied by every published module.
apply(plugin = "maven-publish")

configure<PublishingExtension> {
    repositories {
        fun isycat(id: String, address: String) = maven {
            name = id
            url = uri(address)
            credentials(HttpHeaderCredentials::class) {
                name = "Authorization"
                value = "Bearer " + (System.getenv("ISYCAT_REPO_MASTER_TOKEN") ?: "")
            }
            authentication { create<HttpHeaderAuthentication>("header") }
        }
        isycat("isycat", "https://repo.isycat.com")
        isycat("isycatPrivate", "https://repo.isycat.com/private")
    }
    publications.withType<MavenPublication>().configureEach {
        pom {
            url.set("https://github.com/isycat/fluent-kotlin")
            licenses {
                license {
                    name.set("Apache-2.0")
                    url.set("https://www.apache.org/licenses/LICENSE-2.0")
                }
            }
            developers {
                developer {
                    id.set("isycat")
                    name.set("isycat")
                }
            }
            scm {
                url.set("https://github.com/isycat/fluent-kotlin")
                connection.set("scm:git:https://github.com/isycat/fluent-kotlin.git")
                developerConnection.set("scm:git:ssh://git@github.com/isycat/fluent-kotlin.git")
            }
        }
    }
}
