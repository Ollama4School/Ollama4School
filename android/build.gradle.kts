plugins {
    id("com.android.library") version "8.7.3"
    id("maven-publish")
}

group = "io.github.yojob"
// Release tag (e.g. v1.2.0) -> 1.2.0; local builds get a SNAPSHOT.
version = (findProperty("releaseVersion") as String?)?.removePrefix("v") ?: "1.0.0-SNAPSHOT"

android {
    namespace = "com.ollama4school"
    compileSdk = 34

    defaultConfig {
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

// Java 8 source/target keeps the library usable from any app (desugared down to minSdk 21).
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-Xlint:-options")
}

dependencies {
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("com.google.code.gson:gson:2.11.0")
}

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = group.toString()
            artifactId = "ollama4school"
            version = project.version.toString()
            afterEvaluate { from(components["release"]) }

            pom {
                name.set("Ollama4School")
                description.set("Android client that finds Ollama PCs on the school network and balances questions across them.")
                inceptionYear.set("2026")
                url.set("https://github.com/Ollama4School/Ollama4School")
                licenses {
                    license {
                        name.set("The Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        distribution.set("repo")
                    }
                }
                developers {
                    developer {
                        id.set("Ollama4School")
                        name.set("Ollama4School")
                        url.set("https://github.com/Ollama4School")
                    }
                }
                scm {
                    url.set("https://github.com/Ollama4School/Ollama4School")
                    connection.set("scm:git:git://github.com/Ollama4School/Ollama4School.git")
                    developerConnection.set("scm:git:ssh://git@github.com/Ollama4School/Ollama4School.git")
                }
            }
        }
    }
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/Ollama4School/Ollama4School")
            credentials {
                username = System.getenv("GITHUB_ACTOR") ?: providers.gradleProperty("gpr.user").orNull
                password = System.getenv("GITHUB_TOKEN") ?: providers.gradleProperty("gpr.key").orNull
            }
        }
    }
}
