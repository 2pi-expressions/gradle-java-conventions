// SPDX-FileCopyrightText: 2026 The Gradle Java Conventions Authors
//
// SPDX-License-Identifier: Apache-2.0

package com.twopiexpressions.build

import com.twopiexpressions.quality.gates.java.AnalyzerReportGate
import com.twopiexpressions.quality.gates.java.AnalyzerRuleStandings
import com.sun.source.tree.ClassTree
import com.sun.source.tree.MethodTree
import com.sun.source.tree.Tree
import com.sun.source.tree.VariableTree
import com.sun.source.util.DocTrees
import com.sun.source.util.JavacTask
import com.sun.source.util.TreePathScanner
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Properties
import javax.lang.model.element.Modifier
import javax.tools.Diagnostic
import javax.tools.DiagnosticCollector
import javax.tools.JavaFileObject
import javax.tools.ToolProvider
import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.GradleException
import org.gradle.api.Task
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Provider
import org.gradle.api.plugins.quality.Pmd
import org.gradle.api.plugins.quality.PmdExtension
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.javadoc.Javadoc
import org.gradle.api.tasks.testing.Test
import org.gradle.external.javadoc.JavadocMemberLevel
import org.gradle.external.javadoc.StandardJavadocDocletOptions
import org.gradle.jvm.tasks.Jar
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService

/**
 * Coordinates of the Humanizer's source-intent annotations, which also carry the @PackageAccess reason processor.
 */
private const val HUMANIZER_ANNOTATIONS = "com.2pi-expressions.humanizer:twopi-humanizer-java-annotations"

/**
 * Writes the packaged analyzer profiles into the applying project's build directory.
 */
@CacheableTask
abstract class MaterializeAnalyzerProfiles : DefaultTask() {
    @get:Input
    abstract val profiles: MapProperty<String, String>

    @get:OutputDirectory
    abstract val destination: DirectoryProperty

    @TaskAction
    fun writeProfiles() {
        val directory = destination.get()
        directory.asFile.mkdirs()
        profiles.get().forEach { (name, contents) ->
            directory.file(name).asFile.writeText(contents)
        }
    }
}

private class QualityDependencies(private val catalog: VersionCatalog?, private val defaults: Properties) {
    fun library(alias: String): Any =
        catalog?.findLibrary(alias)?.orElse(null)?.get() ?: defaults.getProperty(alias)

    fun version(alias: String): String =
        catalog?.findVersion(alias)?.orElse(null)?.requiredVersion ?: defaults.getProperty(alias)
}

/**
 * Applies the common Java 25 analysis, documentation, test, and reproducibility profile.
 */
class JavaQualityPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.pluginManager.apply("java-library")
        project.pluginManager.apply("net.ltgt.errorprone")
        project.pluginManager.apply("jacoco")
        project.pluginManager.apply("pmd")

        project.repositories.mavenCentral()

        val catalog = project.rootProject.extensions.findByType(VersionCatalogsExtension::class.java)
            ?.find("libs")?.orElse(null)
        val defaults = Properties().apply {
            requireNotNull(JavaQualityPlugin::class.java.getResourceAsStream("quality-defaults.properties")).use(::load)
        }
        val libraries = QualityDependencies(catalog, defaults)
        val profiles = project.tasks.register("materializeAnalyzerProfiles", MaterializeAnalyzerProfiles::class.java) {
            destination.set(project.layout.buildDirectory.dir("java-quality/profiles"))
            profiles.set(listOf("errorprone.cfg", "pmd.xml", "pmd-package-access.xml", "spotbugs-exclude.xml")
                .associateWith { name ->
                    requireNotNull(AnalyzerReportGate::class.java.getResourceAsStream("/com/twopiexpressions/quality/gates/profiles/$name")) {
                        "The quality gates library is missing its packaged profile $name"
                    }.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                })
        }
        val analyzerProfiles = profiles.flatMap { it.destination }
        val annotations = annotationCoordinates(project)
        configureDependencies(project, libraries, annotations)
        configureCompilation(project, analyzerProfiles)
        configurePmd(project, libraries, analyzerProfiles, annotations != null)
        configureSpotBugs(project, libraries, analyzerProfiles)
        configureDocumentation(project)
        configureTestsAndArchives(project)
    }

    private fun annotationCoordinates(project: Project): String? {
        val annotationsVersion = project.providers.gradleProperty("twopi.humanizerAnnotationsVersion").orNull
            ?: "0.0.0-local".takeIf {
                project.gradle.includedBuilds.any { it.name == "twopi-code-humanizer-java-annotations" }
            }
        return annotationsVersion?.let { "$HUMANIZER_ANNOTATIONS:$it" }
    }

    private fun configureDependencies(project: Project, libraries: QualityDependencies, annotations: String?) {
        project.dependencies.apply {
            add("errorprone", libraries.library("errorprone-core"))
            add("compileOnlyApi", libraries.library("errorprone-annotations"))
            add("compileOnlyApi", libraries.library("jspecify"))
            add("compileOnlyApi", libraries.library("spotbugs-annotations"))
            add("testCompileOnly", libraries.library("errorprone-annotations"))
            add("testCompileOnly", libraries.library("jspecify"))
            add("testCompileOnly", libraries.library("spotbugs-annotations"))
            add("testImplementation", platform(libraries.library("junit-bom")))
            add("testImplementation", libraries.library("junit-jupiter"))
            add("testRuntimeOnly", libraries.library("junit-launcher"))
        }
        // The annotations artifact also carries the processor that fails compilation on a blank @PackageAccess
        // reason; every source set runs it.
        if (annotations != null) {
            project.extensions.getByType(SourceSetContainer::class.java).configureEach {
                project.dependencies.add(compileOnlyConfigurationName, annotations)
                project.dependencies.add(annotationProcessorConfigurationName, annotations)
            }
        }
    }

    private fun configureCompilation(project: Project, analyzerProfiles: Provider<Directory>) {
        project.extensions.getByType(JavaPluginExtension::class.java).apply {
            toolchain.languageVersion.set(JavaLanguageVersion.of(25))
            withSourcesJar()
            withJavadocJar()
        }
        project.tasks.withType(JavaCompile::class.java).configureEach {
            options.encoding = "UTF-8"
            // Once a processor runs, the processing lint reports every annotation that no processor claims.
            options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all", "-Xlint:-processing", "-Werror"))
            options.errorprone {
                argumentFiles.from(analyzerProfiles.map { it.file("errorprone.cfg") })
            }
        }
    }

    private fun configurePmd(
        project: Project,
        libraries: QualityDependencies,
        analyzerProfiles: Provider<Directory>,
        requirePackageAccess: Boolean,
    ) {
        val signalBaseline = project.layout.projectDirectory.file(
            "config/analyzer-signal-baseline.txt"
        )
        val standardProfile = analyzerProfiles.map { it.file("pmd.xml") }
        val packageAccessProfile = analyzerProfiles.map { it.file("pmd-package-access.xml") }
        val toolchain = project.extensions.getByType(JavaPluginExtension::class.java).toolchain
        val analysisJava = project.extensions.getByType(JavaToolchainService::class.java).launcherFor(toolchain)
        project.dependencies.add(
            "pmd",
            project.files(
                AnalyzerReportGate::class.java.protectionDomain.codeSource.location
            ),
        )
        project.dependencies.add(
            "pmd",
            "net.sourceforge.pmd:pmd-ant:${libraries.version("pmd")}",
        )
        project.dependencies.add(
            "pmd",
            "net.sourceforge.pmd:pmd-java:${libraries.version("pmd")}",
        )
        project.extensions.getByType(PmdExtension::class.java).apply {
            toolVersion = libraries.version("pmd")
            isConsoleOutput = false
            isIgnoreFailures = true
            rulesMinimumPriority.set(5)
            ruleSetFiles = project.files(standardProfile)
            ruleSets = emptyList()
        }
        project.tasks.withType(Pmd::class.java).configureEach {
            if (name == "pmdMain" && requirePackageAccess) {
                ruleSetFiles = project.files(standardProfile, packageAccessProfile)
            }
            classpath = (classpath ?: project.files()).plus(
                project.files(analysisJava.map { it.metadata.installationPath.file("lib/jrt-fs.jar") })
            )
            reports.apply {
                xml.required.set(true)
                html.required.set(true)
            }
            inputs.files(project.provider {
                signalBaseline.asFile.takeIf(File::isFile)?.let(::listOf) ?: emptyList<File>()
            })
            doLast {
                if (!isWritingAnalyzerSignalBaseline(project)) {
                    verifyCurrentAnalyzerReports(
                        project,
                        listOf(reports.xml.outputLocation.get().asFile),
                        signalBaseline.asFile,
                    )
                }
            }
        }

        val defensiveFinal = project.tasks.register("verifyDefensiveFinalLocals") {
            group = "verification"
            description = "Rejects Java locals that can still be declared final."
            dependsOn(project.tasks.withType(Pmd::class.java))
            val reports = project.layout.buildDirectory.dir("reports/pmd")
            inputs.dir(reports)
            doLast {
                val failures = expectedAnalyzerReports(project).filter { it.parentFile.name == "pmd" }
                    .filter { "rule=\"LocalVariableCouldBeFinal\"" in it.readText() }
                    .sorted()
                require(failures.isEmpty()) {
                    "PMD found local variables that must be final in: " +
                        failures.joinToString { it.relativeTo(project.projectDir).path }
                }
            }
        }
        val analyzerStandings = project.tasks.register("verifyAnalyzerStandings") {
            group = "verification"
            description =
                "Fails blocking analyzer findings, new unassessed signals, and stale signal-baseline entries."
            dependsOn(project.tasks.withType(Pmd::class.java))
            dependsOn(project.tasks.matching { it.name.startsWith("spotbugs") })
            val reports = project.layout.buildDirectory.dir("reports")
            inputs.files(project.fileTree(reports) {
                include("pmd/*.xml")
                include("spotbugs/*.xml")
            })
            if (signalBaseline.asFile.exists()) {
                inputs.file(signalBaseline)
            }
            doLast {
                val result = AnalyzerReportGate.verify(
                    project.projectDir.toPath(),
                    expectedAnalyzerReports(project).map(File::toPath),
                    signalBaseline.asFile.toPath(),
                    AnalyzerRuleStandings.getBlockingPmdRules(),
                    AnalyzerRuleStandings.getBlockingSpotBugsRules(),
                )
                if (!result.isPassing) {
                    throw GradleException(result.describeFailure(30))
                }
            }
        }
        project.tasks.register("writeAnalyzerSignalBaseline") {
            group = "build setup"
            description =
                "Replaces this module's exact analyzer signal baseline after an explicit findings assessment."
            dependsOn(project.tasks.withType(Pmd::class.java))
            dependsOn(project.tasks.matching { it.name.startsWith("spotbugs") })
            doLast {
                AnalyzerReportGate.writeSignalBaseline(
                    project.projectDir.toPath(),
                    expectedAnalyzerReports(project).map(File::toPath),
                    signalBaseline.asFile.toPath(),
                    AnalyzerRuleStandings.getBlockingPmdRules(),
                    AnalyzerRuleStandings.getBlockingSpotBugsRules(),
                )
            }
        }
        project.tasks.named("check").configure {
            dependsOn(defensiveFinal)
            dependsOn(analyzerStandings)
        }
    }

    private fun configureSpotBugs(project: Project, libraries: QualityDependencies, analyzerProfiles: Provider<Directory>) {
        val signalBaseline = project.layout.projectDirectory.file(
            "config/analyzer-signal-baseline.txt"
        )
        val analyzer = project.configurations.create("spotbugsAnalyzer") {
            isCanBeConsumed = false
            isCanBeResolved = true
        }
        project.dependencies.add(
            analyzer.name,
            libraries.library("spotbugs")
        )
        project.dependencies.add(
            analyzer.name,
            libraries.library("slf4j-simple")
        )
        val excludeFilter = analyzerProfiles.map { it.file("spotbugs-exclude.xml") }
        project.extensions.getByType(SourceSetContainer::class.java).configureEach {
            val sourceSet = this
            val suffix = name.replaceFirstChar { it.uppercase() }
            val report = project.layout.buildDirectory.file("reports/spotbugs/$name.xml")
            val analyze = project.tasks.register("spotbugs$suffix", JavaExec::class.java) {
                group = "verification"
                description =
                    "Runs maximum-effort non-experimental SpotBugs on the ${sourceSet.name} source set."
                dependsOn(project.tasks.named(sourceSet.classesTaskName))
                classpath = analyzer
                mainClass.set("edu.umd.cs.findbugs.LaunchAppropriateUI")
                maxHeapSize = "2g"
                inputs.files(sourceSet.output.classesDirs, sourceSet.compileClasspath)
                inputs.file(excludeFilter)
                inputs.files(project.provider {
                    signalBaseline.asFile.takeIf(File::isFile)?.let(::listOf) ?: emptyList<File>()
                })
                outputs.file(report)
                onlyIf { sourceSet.output.classesDirs.files.any(File::exists) }
                doFirst {
                    report.get().asFile.parentFile.mkdirs()
                    setArgs(listOf(
                        "-textui",
                        "-effort:max",
                        "-low",
                        "-exclude",
                        excludeFilter.get().asFile.absolutePath,
                        "-auxclasspath",
                        sourceSet.compileClasspath.asPath,
                        "-xml:withMessages=${report.get().asFile.absolutePath}",
                    ) + sourceSet.output.classesDirs.files
                        .filter(File::exists)
                        .sorted()
                        .map(File::getAbsolutePath))
                }
                doLast {
                    if (!isWritingAnalyzerSignalBaseline(project)) {
                        verifyCurrentAnalyzerReports(
                            project,
                            listOf(report.get().asFile),
                            signalBaseline.asFile,
                        )
                    }
                }
            }
            project.tasks.named("check").configure { dependsOn(analyze) }
        }
    }

    private fun verifyCurrentAnalyzerReports(
        project: Project,
        reportFiles: Collection<File>,
        signalBaseline: File,
    ) {
        val result = AnalyzerReportGate.verifyCurrent(
            project.projectDir.toPath(),
            reportFiles.map(File::toPath),
            signalBaseline.toPath(),
            AnalyzerRuleStandings.getBlockingPmdRules(),
            AnalyzerRuleStandings.getBlockingSpotBugsRules(),
        )
        if (!result.isPassing) {
            throw GradleException(result.describeFailure(30))
        }
    }

    /**
     * Returns the reports that this build's analyzer tasks were expected to produce: the XML report of every PMD and
     * SpotBugs task in the task graph, except a task that had no source or whose `onlyIf` skipped it. The verifier
     * then fails a missing one instead of reading it as clean, and a report left behind by a removed source set no
     * longer counts.
     */
    private fun expectedAnalyzerReports(project: Project): List<File> {
        val graph = project.gradle.taskGraph
        val produced = { task: Task -> graph.hasTask(task) && task.state.skipMessage !in setOf("NO-SOURCE", "SKIPPED") }
        val pmd = project.tasks.withType(Pmd::class.java).filter(produced).map {
            it.reports.xml.outputLocation.get().asFile
        }
        val spotBugs = project.tasks.withType(JavaExec::class.java)
            .filter { it.name.startsWith("spotbugs") }
            .filter(produced)
            .flatMap { it.outputs.files.files }
        return (pmd + spotBugs).sorted()
    }

    private fun isWritingAnalyzerSignalBaseline(project: Project): Boolean {
        val taskPath = if (project.path == ":") {
            ":writeAnalyzerSignalBaseline"
        } else {
            "${project.path}:writeAnalyzerSignalBaseline"
        }
        return project.gradle.taskGraph.hasTask(taskPath)
    }

    private fun configureDocumentation(project: Project) {
        val strict = project.providers.gradleProperty("twopiStrictJavadoc")
            .map(String::toBoolean)
            .orElse(false)
        val publicSurface = project.tasks.named("javadoc", Javadoc::class.java)
        publicSurface.configure {
            isFailOnError = true
            (options as StandardJavadocDocletOptions).apply {
                encoding = "UTF-8"
                charSet = "UTF-8"
                addBooleanOption(if (strict.get()) "Xdoclint:all" else "Xdoclint:all,-missing", true)
                addBooleanOption("Werror", true)
                addStringOption("Xmaxwarns", "10000")
                quiet()
            }
        }

        val mainSources = project.extensions.getByType(SourceSetContainer::class.java).named("main")
        val privateSurface = project.tasks.register("privateSurfaceJavadoc", Javadoc::class.java) {
            group = "verification"
            description = "Verifies every maintained production JavaDoc contract without publishing private API."
            source(mainSources.map { it.allJava })
            javadocTool.set(publicSurface.flatMap { it.javadocTool })
            classpath = mainSources.get().output.classesDirs
                .plus(mainSources.get().compileClasspath)
                .plus(
                    project.files(javadocTool.map { it.metadata.installationPath.file("lib/jrt-fs.jar") })
                )
            destinationDir = project.layout.buildDirectory
                .dir("docs/private-surface-javadoc")
                .get()
                .asFile
            dependsOn(project.tasks.named("classes"))
            isFailOnError = true
            (options as StandardJavadocDocletOptions).apply {
                encoding = "UTF-8"
                charSet = "UTF-8"
                memberLevel = JavadocMemberLevel.PRIVATE
                addBooleanOption(if (strict.get()) "Xdoclint:all" else "Xdoclint:all,-missing", true)
                addBooleanOption("Werror", true)
                addStringOption("Xmaxwarns", "10000")
                quiet()
            }
        }

        val documentationRatchet = project.tasks.register("verifyDeclaredMemberJavadoc") {
            group = "verification"
            description = "Prevents the exact set of undocumented maintained declarations from changing silently."
            val authoredSources = project.fileTree("src/main") { include("**/*.java") }
            val baseline = project.rootProject.layout.projectDirectory.file(
                "config/javadoc-baseline.properties"
            )
            val report = project.layout.buildDirectory.file(
                "reports/documentation/undocumented-declarations.txt"
            )
            inputs.files(authoredSources)
            if (baseline.asFile.exists()) {
                inputs.file(baseline)
            }
            outputs.file(report)
            doLast {
                val undocumented = undocumentedDeclarations(project, authoredSources.files)
                val reportFile = report.get().asFile
                reportFile.parentFile.mkdirs()
                reportFile.writeText(
                    undocumented.joinToString(separator = "\n", postfix = if (undocumented.isEmpty()) "" else "\n"),
                    StandardCharsets.UTF_8
                )
                val digest = sha256(undocumented.joinToString("\n"))
                val actual = "${undocumented.size}:$digest"
                val properties = Properties()
                if (baseline.asFile.exists()) {
                    baseline.asFile.inputStream().use(properties::load)
                }
                val key = project.path.removePrefix(":")
                val expected = properties.getProperty(key)
                require(expected == actual || expected == null && undocumented.isEmpty()) {
                    "JavaDoc declaration baseline differs for $key: expected=${expected ?: "<none>"}, " +
                        "actual=$actual; inspect ${reportFile.relativeTo(project.rootProject.projectDir)} and " +
                        "update only after confirming the undocumented set did not grow or trade entries"
                }
            }
        }
        project.tasks.named("check").configure {
            dependsOn(project.tasks.named("javadoc"))
            dependsOn(privateSurface)
            dependsOn(documentationRatchet)
        }
    }

    private fun configureTestsAndArchives(project: Project) {
        project.tasks.withType(Test::class.java).configureEach {
            useJUnitPlatform()
            project.providers.gradleProperty("twopiTestSeed").orNull?.let { seed ->
                systemProperty("twopi.test.seed", seed)
            }
        }
        project.tasks.withType(AbstractArchiveTask::class.java).configureEach {
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
        }
        project.tasks.withType(Jar::class.java).configureEach {
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
        }
    }

    private fun undocumentedDeclarations(project: Project, sources: Set<File>): List<String> {
        if (sources.isEmpty()) {
            return emptyList()
        }
        val compiler = ToolProvider.getSystemJavaCompiler()
            ?: error("The JavaDoc declaration ratchet requires a JDK, not a JRE")
        val diagnostics = DiagnosticCollector<JavaFileObject>()
        val failures = mutableListOf<String>()
        compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8).use { files ->
            val units = files.getJavaFileObjectsFromFiles(sources.sortedBy(File::getPath))
            val task = compiler.getTask(
                null,
                files,
                diagnostics,
                listOf("-proc:none", "-encoding", "UTF-8"),
                null,
                units,
            ) as JavacTask
            val docTrees = DocTrees.instance(task)
            task.parse().forEach { unit ->
                val source = File(unit.sourceFile.toUri()).relativeTo(project.projectDir).invariantSeparatorsPath
                object : TreePathScanner<Unit, Unit>() {
                    private val types = ArrayDeque<String>()
                    private val enclosingKinds = ArrayDeque<Tree.Kind>()

                    private fun requireDocumentation(identity: String) {
                        if (docTrees.getDocCommentTree(currentPath) == null) {
                            failures.add("$source|$identity")
                        }
                    }

                    override fun visitClass(node: ClassTree, unused: Unit?) {
                        val name = node.simpleName.toString()
                        if (name.isNotEmpty()) {
                            requireDocumentation("type|${(types + name).joinToString(".")}")
                            types.addLast(name)
                        }
                        enclosingKinds.addLast(node.kind)
                        try {
                            super.visitClass(node, unused)
                        } finally {
                            enclosingKinds.removeLast()
                            if (name.isNotEmpty()) {
                                types.removeLast()
                            }
                        }
                    }

                    override fun visitMethod(node: MethodTree, unused: Unit?) {
                        // javac validates @Override during compilation. On an anonymous override, local
                        // documentation can qualify the inherited contract without repeating it.
                        val owner = currentPath.parentPath?.leaf as? ClassTree
                        val anonymousOverride = owner?.simpleName?.length == 0 && node.modifiers.annotations.any {
                            val annotationType = it.annotationType.toString()
                            annotationType == "Override" || annotationType == "java.lang.Override"
                        }
                        if (!anonymousOverride) {
                            val parameters = node.parameters.joinToString(",") { it.type.toString() }
                            requireDocumentation("method|${types.joinToString(".")}#${node.name}($parameters)")
                        }
                        super.visitMethod(node, unused)
                    }

                    override fun visitVariable(node: VariableTree, unused: Unit?) {
                        // A record's components are its non-static members, documented by the record's @param
                        // tags. A record body can declare only static fields, and those need their own comment.
                        if (
                            currentPath.parentPath?.leaf is ClassTree && (
                                enclosingKinds.peekLast() != Tree.Kind.RECORD ||
                                    Modifier.STATIC in node.modifiers.flags
                            )
                        ) {
                            requireDocumentation("field|${types.joinToString(".")}#${node.name}")
                        }
                        super.visitVariable(node, unused)
                    }
                }.scan(unit, Unit)
            }
        }
        val compilerErrors = diagnostics.diagnostics.filter { it.kind == Diagnostic.Kind.ERROR }
        require(compilerErrors.isEmpty()) { compilerErrors.joinToString("\n") }
        return failures.sorted()
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(StandardCharsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
