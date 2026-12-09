// SPDX-FileCopyrightText: 2026 The Gradle Java Conventions Authors
//
// SPDX-License-Identifier: Apache-2.0

plugins {
    id("com.gradle.plugin-publish") version "2.2.1"
    id("com.2pi-expressions.gradle.build-identity")
    `maven-publish`
    `kotlin-dsl`
    id("org.cyclonedx.bom") version "3.6.1" apply false
    id("org.graalvm.buildtools.native") version "1.1.19" apply false
}

group = "com.2pi-expressions.gradle"
apply(plugin = "org.cyclonedx.bom")

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
    withJavadocJar()
}

tasks.named<Jar>("javadocJar") {
    from("src/main/javadoc")
}

tasks.withType<Jar>().configureEach {
    from(files("LICENSE", "NOTICE")) { into("META-INF") }
}

// Standalone and composite builds can run concurrently. Each composite writes its included convention output
// under the consuming build directory.
val outermostGradle = generateSequence(gradle) { it.parent }.last()
if (outermostGradle != gradle) {
    val portalIdentity = gradle.buildPath.removePrefix(":").replace(':', '-').ifBlank { "standalone" }
    layout.buildDirectory.set(
        outermostGradle.startParameter.currentDir.resolve(
            "build/included-builds/twopi-gradle-java-conventions-$portalIdentity"
        )
    )
}

repositories {
    gradlePluginPortal {
        content { excludeGroupByRegex("org[.]junit([.].*)?") }
    }
    mavenCentral()
}

val conventionsCatalog = extensions.getByType<VersionCatalogsExtension>().named("libs")
val defaultQualityInputs = mapOf(
    "pmd" to conventionsCatalog.findVersion("pmd").orElseThrow().requiredVersion,
) + listOf(
    "errorprone-core", "errorprone-annotations", "jspecify", "spotbugs", "spotbugs-annotations",
    "junit-bom", "junit-jupiter", "junit-launcher", "slf4j-simple",
).associateWith { alias ->
    val dependency = conventionsCatalog.findLibrary(alias).orElseThrow().get()
    val coordinate = "${dependency.module.group}:${dependency.module.name}"
    dependency.versionConstraint.requiredVersion.let { version ->
        if (version.isEmpty()) coordinate else "$coordinate:$version"
    }
}

val writeQualityDefaults = tasks.register("writeQualityDefaults") {
    val output = layout.buildDirectory.file("generated/quality-defaults/quality-defaults.properties")
    inputs.properties(defaultQualityInputs)
    outputs.file(output)
    doLast {
        val file = output.get().asFile
        file.parentFile.mkdirs()
        file.writeText(defaultQualityInputs.entries.joinToString("\n", postfix = "\n") { (name, value) ->
            "$name=$value"
        })
    }
}

tasks.processResources {
    from(writeQualityDefaults) {
        into("com/twopiexpressions/build")
    }
}

dependencies {
    implementation("org.cyclonedx.bom:org.cyclonedx.bom.gradle.plugin:3.6.1")
    implementation("org.graalvm.buildtools.native:org.graalvm.buildtools.native.gradle.plugin:1.1.19")
    implementation(libs.errorprone.gradle.plugin)
    val qualityGatesVersion = providers.gradleProperty("twopi.javaQualityGatesVersion").getOrElse("0.0.0-local")
    implementation("com.2pi-expressions.quality.gates:twopi-java-quality-gates:$qualityGatesVersion")
    testImplementation(gradleTestKit())
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

gradlePlugin {
    website.set("https://github.com/2pi-expressions/gradle-java-conventions")
    vcsUrl.set("https://github.com/2pi-expressions/gradle-java-conventions.git")
    plugins.configureEach {
        tags.set(listOf("java", "conventions", "quality"))
    }
    plugins {
        create("javaQuality") {
            id = "com.2pi-expressions.java-quality"
            implementationClass = "com.twopiexpressions.build.JavaQualityPlugin"
            displayName = "2pi common Java quality conventions"
            description = "Applies the shared Java 25 analysis, documentation, and evidence profile."
        }
        create("javaSupplyChain") {
            id = "com.2pi-expressions.java-supply-chain"
            implementationClass = "com.twopiexpressions.build.JavaSupplyChainPlugin"
            displayName = "2pi Java supply-chain inventory conventions"
            description = "Generates direct and aggregate CycloneDX dependency and license inventories."
        }
        create("javaNativeCli") {
            id = "com.2pi-expressions.java-native-cli"
            implementationClass = "com.twopiexpressions.build.JavaNativeCliPlugin"
            displayName = "2pi GraalVM native Java CLI conventions"
            description = "Configures Java command-line and CLI-launched GUI modules for standalone native images."
        }
    }
}

tasks.named<com.gradle.publish.PublishTask>("publishPlugins") {
    val releaseTag = "v${project.version}"
    val publish = providers.environmentVariable("RELEASE_PUBLISH")
    val authority = providers.environmentVariable("TWOPI_BUILD_AUTHORITY")
    val actions = providers.environmentVariable("GITHUB_ACTIONS")
    val event = providers.environmentVariable("GITHUB_EVENT_NAME")
    val ref = providers.environmentVariable("GITHUB_REF")
    doFirst {
        if (!validateOnly.getOrElse(false)) {
            require(
                publish.orNull == "true" && authority.orNull == "official" &&
                    actions.orNull == "true" && event.orNull == "push" && ref.orNull == "refs/tags/$releaseTag"
            ) { "Plugin publication requires an enabled official GitHub tag push." }
        }
    }
}

val sharedTestDependencyCache = providers.environmentVariable("GRADLE_RO_DEP_CACHE")
val offlineTestDependencyCache = layout.buildDirectory.dir("testkit-dependencies")
val prepareOfflineTestDependencyCache = tasks.register<Sync>("prepareOfflineTestDependencyCache") {
    from(gradle.gradleUserHomeDir.resolve("caches/modules-2")) {
        exclude("*.lock", "gc.properties")
    }
    into(offlineTestDependencyCache.map { it.dir("modules-2") })
}

tasks.test {
    useJUnitPlatform()
    if (gradle.startParameter.isOffline) {
        if (!sharedTestDependencyCache.isPresent) {
            dependsOn(prepareOfflineTestDependencyCache)
        }
        systemProperty(
            "twopi.test.offlineDependencyCache",
            sharedTestDependencyCache.orElse(offlineTestDependencyCache.map { it.asFile.absolutePath }).get()
        )
    }
}

tasks.named("check") {
    dependsOn("cyclonedxBom")
}

allprojects {
    pluginManager.withPlugin("maven-publish") {
        extensions.configure<PublishingExtension> {
            repositories.maven {
                name = "releaseStaging"
                url = rootProject.layout.buildDirectory.dir("release-maven").get().asFile.toURI()
            }
        }
    }
}

tasks.register("stageMavenPublications") {
    group = "publishing"
    description = "Assembles the versioned artifacts in the local release Maven repository."
    dependsOn(provider {
        allprojects.flatMap { module ->
            module.tasks.withType<org.gradle.api.publish.maven.tasks.PublishToMavenRepository>()
                .filter { it.repository.name == "releaseStaging" }
        }
    })
}

allprojects {
    pluginManager.withPlugin("maven-publish") {
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                pom {
                    name.set(artifactId)
                    description.convention("Gradle Java Conventions")
                    url.set("https://github.com/2pi-expressions/gradle-java-conventions")
                    licenses {
                        license {
                            name.set("Apache License 2.0")
                            url.set("https://www.apache.org/licenses/LICENSE-2.0")
                        }
                    }
                    developers {
                        developer {
                            id.set("authors")
                            name.set("The Gradle Java Conventions Authors")
                        }
                    }
                    scm {
                        url.set("https://github.com/2pi-expressions/gradle-java-conventions")
                        connection.set("scm:git:https://github.com/2pi-expressions/gradle-java-conventions.git")
                    }
                }
            }
        }
    }
}
