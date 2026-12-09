// SPDX-FileCopyrightText: 2026 The Gradle Java Conventions Authors
//
// SPDX-License-Identifier: Apache-2.0

import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.testing.jacoco.tasks.JacocoReport
import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.jacoco.core.internal.analysis.ClassAnalyzer
import org.jacoco.core.internal.analysis.ClassCoverageImpl
import org.jacoco.core.internal.analysis.StringPool
import org.jacoco.core.internal.data.CRC64
import org.jacoco.core.internal.flow.ClassProbesAdapter
import org.jacoco.core.internal.flow.IFrame
import org.jacoco.core.internal.flow.MethodProbesVisitor
import org.jacoco.core.internal.instr.InstrSupport
import org.jacoco.core.tools.ExecFileLoader
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.AbstractInsnNode
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.JumpInsnNode
import org.objectweb.asm.tree.LabelNode
import org.objectweb.asm.tree.LineNumberNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.MethodNode
import org.objectweb.asm.tree.TypeInsnNode
import org.w3c.dom.Element

buildscript {
    repositories { mavenCentral() }
    dependencies {
        val version = project.extensions.getByType<JacocoPluginExtension>().toolVersion
        classpath("org.jacoco:org.jacoco.core:$version")
    }
}

val coverageSubject = project.name
val coverage = tasks.named<JacocoReport>(extra["coverageReviewTask"] as String)
val ledger = if (extra.has("coverageReviewLedger")) {
    extra["coverageReviewLedger"] as RegularFile
} else {
    layout.projectDirectory.file("docs/coverage-gaps.md")
}
val reviewGaps = !extra.has("coverageReviewGaps") || extra["coverageReviewGaps"] as Boolean
val importedRecordings = if (extra.has("coverageReviewImportedRecordings")) {
    files(extra["coverageReviewImportedRecordings"])
} else {
    files()
}
val importedFiles = importedRecordings.files.toList()
val additionalEvidence = importedFiles.isNotEmpty() ||
    (extra.has("coverageReviewAdditionalEvidence") && extra["coverageReviewAdditionalEvidence"] as Boolean)
val coverageLabel = extra.properties["coverageReviewLabel"] as? String
    ?: if (additionalEvidence) "expanded test coverage" else "standard test coverage"
val coverageTitle = "$coverageSubject $coverageLabel"
val coverageGroups = if (extra.has("coverageReviewGroups")) {
    @Suppress("UNCHECKED_CAST")
    (extra["coverageReviewGroups"] as Map<String, Set<String>>)
} else {
    emptyMap()
}
require(extra.has("coverageReviewSuites")) { "$coverageSubject must declare the test kinds and suites covered by ${coverage.name}" }
@Suppress("UNCHECKED_CAST")
val declaredSuites = extra["coverageReviewSuites"] as Map<String, List<String>>
require((declaredSuites.isNotEmpty() || importedFiles.isNotEmpty()) && declaredSuites.all { (kind, suites) ->
    kind.isNotBlank() && suites.isNotEmpty() && suites.none(String::isBlank)
}) { "$coverageSubject must name at least one test kind and its contributing suites" }
val suites = declaredSuites.toMutableMap()
if (importedFiles.isNotEmpty()) {
    val importedSuites = providers.gradleProperty("coverageImportedSuites").orNull
    require(!importedSuites.isNullOrBlank()) {
        "Name the kind and suite of each imported coverage run with -PcoverageImportedSuites='kind=suite; kind=suite'"
    }
    val labels = importedSuites.split(';')
    require(labels.size == importedFiles.size) { "Declare one kind=suite label per imported coverage file, in file order" }
    for ((recording, entry) in importedFiles.zip(labels)) {
        val kind = entry.substringBefore('=').trim()
        val suite = entry.substringAfter('=', "").trim()
        require(kind.isNotEmpty() && suite.isNotEmpty()) { "Invalid imported coverage suite '$entry', expected kind=suite" }
        suites[kind] = suites[kind].orEmpty() + "$suite (imported `${recording.name}`)"
    }
}
@Suppress("UNCHECKED_CAST")
val exclusions = if (extra.has("coverageReviewExclusions")) extra["coverageReviewExclusions"] as List<String> else emptyList()
val scope = if (suites.size == 1) "the single test kind below" else "the test kinds below"
val coverageDescription = "This report combines recorded executions from $scope. " +
    "A production location exercised by multiple suites is counted once."
val exclusionsHeading = "Evidence outside this report"
val evidenceLimit = extra.properties["coverageReviewEvidenceLimit"] as? String
val basis = listOf("## Coverage evidence", "", coverageDescription, "") +
    (evidenceLimit?.let { listOf(it, "") } ?: emptyList()) +
    suites.map { (kind, runs) -> "- **$kind** — ${runs.joinToString(", ")}." } +
    if (exclusions.isEmpty()) emptyList() else listOf("", "## $exclusionsHeading", "") + exclusions.map { "- $it" }

coverage.configure {
    reports.xml.required.set(true)
    executionData.from(importedRecordings)
    val evidence = providers.provider { reports.xml.outputLocation.get().asFile.resolveSibling("coverage-evidence.md") }
    inputs.property("coverageEvidence", basis)
    inputs.property("coverageTitle", coverageTitle)
    outputs.file(evidence)
    doFirst {
        require(importedFiles.all { it.isFile && it.length() > 0 }) {
            "Every imported coverage recording for $coverageSubject must exist and contain data"
        }
    }
    doLast {
        evidence.get().writeText((listOf("# $coverageTitle", "") + basis).joinToString("\n", postfix = "\n"))
        if (reports.html.required.get()) {
            val index = reports.html.entryPoint
            val html = index.readText()
            require("</h1>" in html) { "Cannot locate the JaCoCo overview heading in $index" }
            val disclosure = buildString {
                append("<div><h2>Coverage evidence</h2><p>").append(coverageDescription).append("</p>")
                evidenceLimit?.let { append("<p>").append(htmlText(it)).append("</p>") }
                append("<ul>")
                for ((kind, runs) in suites) {
                    append("<li><strong>").append(htmlText(kind)).append("</strong> — ")
                    append(htmlText(runs.joinToString(", "))).append(".</li>")
                }
                append("</ul>")
                if (exclusions.isNotEmpty()) {
                    append("<h2>").append(exclusionsHeading).append("</h2><ul>")
                    for (exclusion in exclusions) append("<li>").append(htmlText(exclusion)).append("</li>")
                    append("</ul>")
                }
                append("</div>")
            }
            index.writeText(html.replaceFirst("</h1>", " $coverageLabel</h1>$disclosure"))
        }
    }
}
// Report properties belong to the nested Gradle Report object. Track the task dependency explicitly.
val xml = providers.provider { coverage.get().reports.xml.outputLocation.get().asFile }
val coverageSources = coverage.map { it.sourceDirectories }
val coverageClasses = coverage.map { it.classDirectories }
val coverageRecordings = coverage.map { it.executionData }
val markdown = xml.map { it.resolveSibling("coverage.md") }
val companion = xml.map { it.resolveSibling("coverage-gaps.md") }
val grouped = coverageGroups.isNotEmpty()
val methodColumns = "| Method | Source | Line coverage | Branch coverage | Missed instructions"
val methodDivider = "| --- | --- | ---: | ---: | ---:"
val renderMeasuredCoverage = if (grouped || !reviewGaps) tasks.register("renderMeasuredCoverage") {
    group = "verification"
    description = "Reports measured test coverage and names the contributing test kinds and suites."
    dependsOn(coverage)
    inputs.file(xml)
    inputs.files(coverageSources).withPropertyName("coverageSourceMarkers").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(coverageClasses).withPropertyName("coverageClasses").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(coverageRecordings).withPropertyName("coverageRecordings").withPathSensitivity(PathSensitivity.NONE)
    inputs.property("coverageGroups", coverageGroups)
    inputs.property("coverageEvidence", basis)
    inputs.property("coverageTitle", coverageTitle)
    outputs.file(markdown)
    doLast {
        val root = readCoverage(xml.get())
        val guards = analyzeGuards(coverageClasses.get(), coverageRecordings.get())
        val rows = coverageSummary(coverageTitle, root, basis, coverageGroups, coverageSources.get().files, guards) +
            listOf("", "## Uncovered methods", "", "$methodColumns |", "$methodDivider |") +
            uncoveredMethods(root).map { it.measuredRow() + " |" }
        markdown.get().writeText(rows.joinToString("\n", postfix = "\n"))
        verifyAssertions(guards.assertions, markdown.get())
    }
} else null

val verifyCoverageGapClassification = if (reviewGaps) tasks.register("verifyCoverageGapClassification") {
    group = "verification"
    description = "Renders coverage and checks the justification and next action for each uncovered method."
    dependsOn(renderMeasuredCoverage ?: coverage)
    inputs.files(xml, ledger)
    inputs.files(coverageSources).withPropertyName("coverageSourceMarkers").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(coverageClasses).withPropertyName("coverageClasses").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(coverageRecordings).withPropertyName("coverageRecordings").withPathSensitivity(PathSensitivity.NONE)
    inputs.property("additionalEvidence", additionalEvidence)
    inputs.property("coverageTitle", coverageTitle)
    inputs.property("coverageGroups", coverageGroups)
    inputs.property("coverageEvidence", basis)
    val output = if (grouped) companion else markdown
    outputs.file(output)
    doLast {
        val dispositions = linkedMapOf<String, List<String>>()
        val actions = setOf(
            "Remove code", "Improve test", "Add test", "Wait for stabilization",
            "Test invariant", "Retain defensive guard", "Test invariant and guard", "Investigate reachability",
            "Verified by process test", "Exercised in calibration",
            "Cannot exercise", "Use separate evidence"
        )
        for (line in ledger.asFile.readLines().filter { it.startsWith("| `") }) {
            val cells = line.trim('|').split(Regex("""(?<!\\)\|""")).map(String::trim)
            require(cells.size == 4 && cells.all(String::isNotBlank) && cells[2] in actions) {
                "Invalid coverage disposition: $line"
            }
            val key = cells.first().removeSurrounding("`")
            require(dispositions.put(key, cells.drop(1)) == null) { "Duplicate coverage disposition for $key" }
        }

        val root = readCoverage(xml.get())
        val used = mutableSetOf<String>()
        val missing = mutableSetOf<String>()
        val title = if (grouped) "$coverageTitle gaps" else coverageTitle
        val guards = analyzeGuards(coverageClasses.get(), coverageRecordings.get())
        val rows = coverageSummary(title, root, basis, coverageGroups, coverageSources.get().files, guards)
        rows += listOf("", "## Uncovered methods", "")
        rows += if (grouped) {
            listOf(
                "$methodColumns | Classification | Action | Justification and next step |",
                "$methodDivider | --- | --- | --- |"
            )
        } else {
            listOf(
                "| Method | Source | Missed instructions | Missed branches | Classification | Action | Justification and next step |",
                "| --- | --- | ---: | ---: | --- | --- | --- |"
            )
        }
        for (method in uncoveredMethods(root)) {
            val key = if (method.key in dispositions) method.key else method.className
            val explanation = dispositions[key] ?: listOf("Unclassified", "Review required", "Identify the uncovered behavior and its repair.")
            if (key in dispositions) used.add(key) else missing.add(method.key)
            val evidence = if (grouped) method.measuredRow() else method.missedCountRow()
            rows += "$evidence | ${explanation.joinToString(" | ")} |"
        }
        output.get().writeText(rows.joinToString("\n", postfix = "\n"))
        verifyAssertions(guards.assertions, output.get())
        val stale = if (additionalEvidence) emptySet() else dispositions.keys - used
        require(missing.isEmpty() && stale.isEmpty()) {
            "Coverage dispositions differ. Missing: $missing. Stale: $stale. See ${output.get()}."
        }
    }
} else null

tasks.named("check") { dependsOn(verifyCoverageGapClassification ?: checkNotNull(renderMeasuredCoverage)) }

fun htmlText(value: String): String = value.replace("`", "").replace("&", "&amp;")
    .replace("<", "&lt;").replace(">", "&gt;")

fun readCoverage(file: File): Element {
    val parser = DocumentBuilderFactory.newInstance()
    parser.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
    parser.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
    parser.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    return parser.newDocumentBuilder().parse(file).documentElement
}

fun coverageSummary(
    title: String, root: Element, basis: List<String>, groups: Map<String, Set<String>>, sourceRoots: Set<File>,
    guards: GuardBranches
): MutableList<String> {
    val rows = mutableListOf("# $title", "")
    rows += basis + listOf("", "## Measured coverage", "", "These are the raw JaCoCo counters.", "")
    rows += listOf("| Measure | Exercised | Total | Coverage |", "| --- | ---: | ---: | ---: |")
    for (counter in root.directChildren("counter")) {
        val type = counter.getAttribute("type").lowercase().replaceFirstChar(Char::uppercase)
        val exercised = counter.getAttribute("covered").toLong()
        val total = exercised + counter.getAttribute("missed").toLong()
        rows += "| $type | $exercised | $total | ${percentage(exercised, total)} |"
    }
    rows += guardCoverage(root, sourceRoots, groups, guards)
    if (groups.isEmpty()) return rows

    val packages = root.directChildren("package").associateBy { it.getAttribute("name") }
    val claimedPackages = groups.values.flatten()
    val claimed = claimedPackages.toSet()
    require(claimedPackages.size == claimed.size && claimed == packages.keys) {
        "Coverage groups must partition the reported packages. " +
            "Missing: ${packages.keys - claimed}. Unknown: ${claimed - packages.keys}."
    }
    rows += listOf(
        "", "<!-- coverage-summary:start -->", "| Production area | Line coverage | Branch coverage |",
        "| --- | ---: | ---: |"
    )
    for ((label, names) in groups) rows += areaRow(label, names.map(packages::getValue))
    rows += areaRow("**All production modules**", listOf(root))
    rows += "<!-- coverage-summary:end -->"
    return rows
}

class UncoveredMethod(val className: String, private val type: Element, val method: Element, private val counters: List<Element>) {
    val key = "$className#${method.getAttribute("name")}"
    val instructions = missed("INSTRUCTION")
    val branches = missed("BRANCH")

    private fun missed(type: String): Int = counters
        .firstOrNull { it.getAttribute("type") == type }?.getAttribute("missed")?.toInt() ?: 0

    private fun location(): String {
        val descriptor = method.getAttribute("desc").replace("|", "\\|")
        return "| `$key$descriptor` | ${type.getAttribute("sourcefilename")}:${method.getAttribute("line")}"
    }

    val source get() = location()
}

fun UncoveredMethod.measuredRow(): String =
    "$source | ${coverageText(listOf(method), "LINE")} | ${coverageText(listOf(method), "BRANCH")} | $instructions"

fun UncoveredMethod.missedCountRow(): String = "$source | $instructions | $branches"

fun uncoveredMethods(root: Element): List<UncoveredMethod> = root.descendants("class").flatMap { type ->
    val name = type.getAttribute("name").replace('/', '.').replace('$', '.')
    type.directChildren("method").map { UncoveredMethod(name, type, it, it.directChildren("counter")) }
        .filter { it.instructions > 0 || it.branches > 0 }
}

fun Element.descendants(tag: String): List<Element> {
    val nodes = getElementsByTagName(tag)
    return (0 until nodes.length).map { nodes.item(it) as Element }
}

fun Element.directChildren(tag: String): List<Element> = descendants(tag).filter { it.parentNode === this }

fun areaRow(label: String, areas: List<Element>): String =
    "| $label | ${coverageText(areas, "LINE")} | ${coverageText(areas, "BRANCH")} |"

fun coverageCounts(areas: List<Element>, type: String): Pair<Long, Long> {
    val counters = areas.flatMap { it.directChildren("counter") }.filter { it.getAttribute("type") == type }
    val exercised = counters.sumOf { it.getAttribute("covered").toLong() }
    val total = exercised + counters.sumOf { it.getAttribute("missed").toLong() }
    return exercised to total
}

fun coverageText(areas: List<Element>, type: String): String {
    val (exercised, total) = coverageCounts(areas, type)
    return "$exercised/$total (${percentage(exercised, total)})"
}

fun percentage(exercised: Long, total: Long): String =
    if (total == 0L) "—" else "%.1f%%".format(Locale.ROOT, 100.0 * exercised / total)

data class AssertionOutcome(val source: String, val line: Int, val failureBranches: Map<Int, Int>, val failed: Boolean)

data class BranchDestination(val source: String, val from: Int, val to: Int)

data class GuardBranches(val assertions: List<AssertionOutcome>, val destinations: List<BranchDestination>)

fun verifyAssertions(assertions: List<AssertionOutcome>, report: File) {
    val failures = assertions.count { it.failed }
    check(failures == 0) { "$failures production assertion failure(s) observed. See $report." }
}

fun AbstractInsnNode.nextOpcode(): AbstractInsnNode? = generateSequence(next) { it.next }.firstOrNull { it.opcode >= 0 }

fun JumpInsnNode.isConditional(): Boolean =
    opcode in Opcodes.IFEQ..Opcodes.IF_ACMPNE || opcode in Opcodes.IFNULL..Opcodes.IFNONNULL

fun MethodNode.sourceLines(): Map<AbstractInsnNode, Int> {
    val lines = mutableMapOf<AbstractInsnNode, Int>()
    var line = -1
    for (instruction in instructions) {
        if (instruction is LineNumberNode) line = instruction.line
        lines[instruction] = line
    }
    return lines
}

fun conditionalDestinations(source: String, method: MethodNode): List<BranchDestination> {
    val lines = method.sourceLines()
    return method.instructions.filterIsInstance<JumpInsnNode>().filter { it.isConditional() }.flatMap { jump ->
        val from = lines.getValue(jump)
        listOfNotNull(jump.label.nextOpcode(), jump.nextOpcode())
            .map { lines.getValue(it) }.filter { from > 0 && it > 0 && it != from }
            .map { BranchDestination(source, from, it) }
    }
}

// ClassProbesAdapter computes flow from the original method. At analysis time only, give the
// throw its own line so JaCoCo can tell a failed assertion from an unvisited success branch.
class AssertionMethod(
    private val delegate: MethodProbesVisitor,
    private val register: (line: Int, failureBranches: Map<Int, Int>) -> Int
) : MethodProbesVisitor(delegate) {
    override fun accept(method: MethodNode, visitor: MethodVisitor) {
        val lines = method.sourceLines()
        for (instruction in method.instructions.toArray()) {
            if (instruction !is FieldInsnNode || instruction.opcode != Opcodes.GETSTATIC ||
                instruction.name != "\$assertionsDisabled" || instruction.desc != "Z") continue
            val skip = instruction.nextOpcode() as? JumpInsnNode ?: continue
            if (skip.opcode != Opcodes.IFNE) continue
            val thrown = generateSequence(skip.next) { it.next }.takeWhile { it !== skip.label }
                .firstOrNull { it.opcode == Opcodes.ATHROW } ?: continue
            val body = generateSequence(skip.next) { it.next }.takeWhile { it !== thrown }.toList()
            val initializer = generateSequence(thrown.previous) { it.previous }.firstOrNull { it.opcode >= 0 }
            if (initializer !is MethodInsnNode || initializer.owner != "java/lang/AssertionError" ||
                initializer.name != "<init>") continue
            val allocation = body.filterIsInstance<TypeInsnNode>().singleOrNull {
                it.opcode == Opcodes.NEW && it.desc == "java/lang/AssertionError"
            } ?: continue
            val branches = body.takeWhile { it !== allocation }.filterIsInstance<JumpInsnNode>()
                .filter { it.isConditional() }
                .flatMap { jump ->
                    listOf(jump.label.nextOpcode(), jump.nextOpcode()).filter { it === allocation }
                        .map { lines.getValue(jump) }
                }
                .groupingBy { it }.eachCount()
            val throwLine = lines.getValue(thrown)
            val synthetic = register(lines.getValue(instruction), branches)
            val label = LabelNode()
            method.instructions.insertBefore(thrown, LineNumberNode(synthetic, label))
            method.instructions.insert(thrown, LineNumberNode(throwLine, label))
        }
        delegate.accept(method, visitor)
    }

    override fun visitProbe(id: Int) = delegate.visitProbe(id)
    override fun visitInsnWithProbe(opcode: Int, probeId: Int) = delegate.visitInsnWithProbe(opcode, probeId)
    override fun visitJumpInsnWithProbe(opcode: Int, label: Label, probeId: Int, frame: IFrame) =
        delegate.visitJumpInsnWithProbe(opcode, label, probeId, frame)

    override fun visitTableSwitchInsnWithProbes(min: Int, max: Int, dflt: Label, labels: Array<Label>, frame: IFrame) =
        delegate.visitTableSwitchInsnWithProbes(min, max, dflt, labels, frame)

    override fun visitLookupSwitchInsnWithProbes(dflt: Label, keys: IntArray, labels: Array<Label>, frame: IFrame) =
        delegate.visitLookupSwitchInsnWithProbes(dflt, keys, labels, frame)
}

fun analyzeGuards(classes: FileCollection, recordings: FileCollection): GuardBranches {
    val loader = ExecFileLoader()
    recordings.files.filter(File::isFile).forEach(loader::load)
    val outcomes = mutableListOf<AssertionOutcome>()
    val destinations = mutableListOf<BranchDestination>()
    for (file in classes.asFileTree.matching { include("**/*.class") }.files) {
        val bytes = file.readBytes()
        val reader = InstrSupport.classReaderFor(bytes)
        val node = ClassNode()
        reader.accept(node, 0)
        val source = listOf(node.name.substringBeforeLast('/', ""), node.sourceFile.orEmpty())
            .filter(String::isNotEmpty).joinToString("/")
        destinations += node.methods.flatMap { conditionalDestinations(source, it) }
        if (node.methods.none { method ->
                method.instructions.any { it is FieldInsnNode && it.name == "\$assertionsDisabled" }
            }) continue
        var nextLine = node.methods.asSequence().flatMap { it.instructions.asSequence() }
            .filterIsInstance<LineNumberNode>().maxOfOrNull { it.line } ?: 0
        val sites = linkedMapOf<Int, Pair<Int, Map<Int, Int>>>()
        val id = CRC64.classId(bytes)
        val probes = loader.executionDataStore.get(id)?.probes
        val measured = ClassCoverageImpl(node.name, id, false)
        val analyzer = object : ClassAnalyzer(measured, probes, StringPool()) {
            override fun visitMethod(
                access: Int, name: String, descriptor: String, signature: String?, exceptions: Array<String>?
            ): MethodProbesVisitor {
                val method = super.visitMethod(access, name, descriptor, signature, exceptions)
                return AssertionMethod(method) { line, branches ->
                    ++nextLine
                    sites[nextLine] = line to branches
                    nextLine
                }
            }
        }
        node.accept(ClassProbesAdapter(analyzer, false))
        for ((synthetic, site) in sites) {
            val result = measured.getLine(synthetic).instructionCounter
            require(result.totalCount == 1) { "Cannot isolate assertion throw in $source:${site.first}" }
            outcomes.add(AssertionOutcome(source, site.first, site.second, result.coveredCount == 1))
        }
    }
    return GuardBranches(outcomes, destinations)
}

enum class GuardMarker(val prefix: String, val ownsLine: Boolean, val defensivePath: Boolean) {
    INVARIANT("Invariant", true, false),
    DECISION("Defensive decision", true, false),
    PATH("Defensive path", true, true),
    EXPECTED_PATH("Defensive path (expected)", true, true),
    UNREACHABLE_PATH("Unreachable defensive path", true, true),
    MIXED("Defensive", false, false)
}

data class GuardSite(val type: GuardMarker, val source: String, val line: Int, val reason: String) {
    val location get() = "$source:$line"
}

data class GuardLine(val coveredInstructions: Long, val branches: Long, val coveredBranches: Long) {
    companion object {
        fun from(line: Element): GuardLine {
            val ci = line.getAttribute("ci").toLong()
            val cb = line.getAttribute("cb").toLong()
            return GuardLine(ci, cb + line.getAttribute("mb").toLong(), cb)
        }
    }
}

fun guardCoverage(
    root: Element, sourceRoots: Set<File>, groups: Map<String, Set<String>>, guards: GuardBranches
): List<String> {
    val marker = Regex("""^\s*// (Invariant|Defensive(?: decision| path(?: \(expected\))?)?|Unreachable defensive path): (\S.*)$""")
    val sites = mutableListOf<Pair<GuardSite, List<GuardLine>>>()
    val unavailable = mutableListOf<String>()
    val rawMisses = mutableMapOf<Pair<String, Int>, Long>()
    val packages = root.directChildren("package").associateBy { it.getAttribute("name") }
    for (pkg in packages.values) {
        for (source in pkg.directChildren("sourcefile")) {
            val path = listOf(pkg.getAttribute("name"), source.getAttribute("name"))
                .filter(String::isNotEmpty).joinToString("/")
            val coveredLines = source.directChildren("line").associate {
                it.getAttribute("nr").toInt() to GuardLine.from(it)
            }
            for ((line, evidence) in coveredLines) {
                rawMisses[path to line] = evidence.branches - evidence.coveredBranches
            }
            val files = sourceRoots.map { it.resolve(path) }.filter(File::isFile).distinctBy(File::getCanonicalFile)
            if (files.isEmpty()) {
                unavailable.add(path)
                continue
            }
            require(files.size == 1) { "Coverage source $path occurs in multiple source roots" }
            val lines = files.single().readLines()
            val allocated = mutableSetOf<Int>()
            for ((index, line) in lines.withIndex()) {
                val match = marker.matchEntire(line) ?: continue
                val kind = GuardMarker.entries.single { it.prefix == match.groupValues[1] }
                val next = (index + 1 until lines.size).firstOrNull {
                    lines[it].isNotBlank() && !lines[it].trimStart().startsWith("//")
                } ?: error("Coverage marker at $path:${index + 1} has no following statement")
                val explanation = lines.subList(index + 1, next).mapNotNull { continuation ->
                    continuation.trimStart().takeIf { it.startsWith("// ") && marker.matchEntire(continuation) == null }
                        ?.removePrefix("// ")
                }
                val reason = (listOf(match.groupValues[2]) + explanation).joinToString(" ")
                val site = GuardSite(kind, path, next + 1, reason)
                if (!kind.ownsLine) {
                    sites.add(site to emptyList())
                    continue
                }
                val last = if (kind == GuardMarker.INVARIANT) {
                    require(lines[next].trimStart().startsWith("assert ")) {
                        "Invariant marker at ${site.location} must precede a Java assertion"
                    }
                    (next until lines.size).firstOrNull { lines[it].trimEnd().endsWith(';') }
                        ?: error("Unterminated assertion at ${site.location}")
                } else next
                val numbers = (next + 1..last + 1).filter(coveredLines::containsKey)
                require(numbers.isNotEmpty() && numbers.all(allocated::add)) {
                    "Coverage marker at ${site.location} must own a unique executable source location"
                }
                val measurements = numbers.map(coveredLines::getValue)
                require(kind != GuardMarker.DECISION || measurements.single().branches > 0) {
                    "Defensive decision at ${site.location} must begin on its measured conditional line"
                }
                require(!kind.defensivePath || measurements.single().branches == 0L) {
                    "Defensive path at ${site.location} must start with an exclusive, unconditional statement"
                }
                sites.add(site to measurements)
            }
        }
    }

    val rows = mutableListOf("", "## Branch coverage target", "")
    val failures = guards.assertions.filter { it.failed }
    val exemptAssertions = guards.assertions.filterNot { it.failed }.flatMap { assertion ->
        assertion.failureBranches.mapNotNull { (line, count) ->
            val origin = assertion.source to line
            if (origin in rawMisses) origin to count else null
        }
    }
    val assertionsByPackage = exemptAssertions.groupBy { it.first.first.substringBeforeLast('/', "") }
        .mapValues { (_, outcomes) -> outcomes.sumOf { it.second } }
    val decisions = sites.filter { it.first.type == GuardMarker.DECISION }
        .map { (site, _) -> site.source to site.line }.toSet()
    val unreachable = sites.filter { (site, evidence) ->
        site.type == GuardMarker.UNREACHABLE_PATH && evidence.single().coveredInstructions == 0L
    }.map { (site, _) -> site.source to site.line }.toSet()
    val exemptDefensive = guards.destinations.filter { edge ->
        (edge.source to edge.to) in unreachable && (edge.source to edge.from) in decisions
    }
    val exclusions = exemptAssertions + exemptDefensive.map { (it.source to it.from) to 1 }
    for ((origin, edges) in exclusions.groupBy { it.first }) {
        require(edges.sumOf { it.second } <= rawMisses.getValue(origin)) {
            "Excluded outcomes exceed the missed outcomes at ${origin.first}:${origin.second}"
        }
    }
    val defensiveByPackage = exemptDefensive.groupingBy { it.source.substringBeforeLast('/', "") }.eachCount()
    rows += "The target is zero missed outcomes. Branches into unexecuted assertion failures and proven unreachable " +
        "defensive paths are excluded when the bytecode identifies the destination."
    rows += ""
    rows += "| Production area | Exercised | In scope | Missed | Coverage | Assertion failures excluded | Defensive outcomes excluded |"
    rows += "| --- | ---: | ---: | ---: | ---: | ---: | ---: |"
    fun branchTarget(label: String, elements: List<Element>, assertions: Int, defensive: Int) {
        val (covered, rawTotal) = coverageCounts(elements, "BRANCH")
        val total = rawTotal - assertions - defensive
        require(covered <= total) { "Cannot account for excluded branches in $label" }
        rows += "| $label | $covered | $total | ${total - covered} | ${percentage(covered, total)} | $assertions | $defensive |"
    }
    for ((label, names) in groups) {
        branchTarget(
            label, names.map(packages::getValue), names.sumOf { assertionsByPackage[it] ?: 0 },
            names.sumOf { defensiveByPackage[it] ?: 0 }
        )
    }
    branchTarget("**All production modules**", listOf(root), assertionsByPackage.values.sum(), exemptDefensive.size)
    rows += listOf("", "Observed assertion failures: **${failures.size}**.")
    for (failure in failures) rows += "- `${failure.source}:${failure.line}`"
    val recognizedAssertions = guards.assertions.map { it.source to it.line }.toSet()
    val unresolvedAssertions = sites.filter { (site, evidence) ->
        site.type == GuardMarker.INVARIANT && evidence.any { it.branches > 0 } &&
            (site.source to site.line) !in recognizedAssertions
    }
    if (unresolvedAssertions.isNotEmpty()) {
        rows += listOf("", "These marked assertions need bytecode review. Their branches remain in scope.")
        for ((site, _) in unresolvedAssertions) rows += "- `${site.location}`"
    }
    if (exclusions.isNotEmpty()) {
        rows += listOf("", "| Excluded outcome | Source | Count |", "| --- | --- | ---: |")
        for ((origin, counts) in exemptAssertions.groupBy { it.first }.entries.sortedWith(compareBy({ it.key.first }, { it.key.second }))) {
            rows += "| Assertion failure | `${origin.first}:${origin.second}` | ${counts.sumOf { it.second }} |"
        }
        for ((edge, matching) in exemptDefensive.groupBy { it }.entries.sortedWith(compareBy({ it.key.source }, { it.key.from }))) {
            rows += "| Unreachable defensive path | `${edge.source}:${edge.from}` → line ${edge.to} | ${matching.size} |"
        }
    }
    rows += listOf("", "## Defensive code and assertions", "")
    if (unavailable.isNotEmpty()) {
        rows += "Marker lookup was unavailable for ${unavailable.size} reported source files. " +
            "Defensive outcomes in those files remain in scope."
        rows += ""
    }
    if (sites.isEmpty()) {
        rows += "No defensive code or invariant assertions were found in the available sources."
        return rows
    }
    val paths = sites.filter { it.first.type.defensivePath }
    val unexpected = paths.filter { (site, lines) ->
        site.type in setOf(GuardMarker.PATH, GuardMarker.UNREACHABLE_PATH) && lines.single().coveredInstructions > 0
    }
    rows += listOf(
        "| Source classification | Locations | Exercised | Branch outcomes | Exercised outcomes |",
        "| --- | ---: | ---: | ---: | ---: |"
    )
    for (kind in GuardMarker.entries) {
        val selected = sites.filter { it.first.type == kind }
        val lines = selected.flatMap { it.second }
        val exercised = if (kind.ownsLine) selected.count { (_, evidence) ->
            evidence.any { it.coveredInstructions > 0 }
        }.toString() else "—"
        val branches = if (kind.ownsLine) lines.sumOf { it.branches }.toString() else "—"
        val coveredBranches = if (kind.ownsLine) lines.sumOf { it.coveredBranches }.toString() else "—"
        rows += "| ${kind.prefix} | ${selected.size} | $exercised | $branches | $coveredBranches |"
    }
    rows += listOf("", "Unexpected defensive path executions: **${unexpected.size}**.", "")
    rows += listOf("| Source | Classification | Observed execution | Reason |", "| --- | --- | --- | --- |")
    for ((site, evidence) in sites.sortedWith(compareBy({ it.first.source }, { it.first.line }))) {
        val observed = when {
            evidence.isEmpty() -> "Mixed decision"
            evidence.none { it.coveredInstructions > 0 } -> "Unexercised"
            site.type in setOf(GuardMarker.PATH, GuardMarker.UNREACHABLE_PATH) -> "**Unexpected**"
            else -> "Exercised"
        }
        rows += "| `${site.location}` | ${site.type.prefix} | $observed | ${site.reason.replace("|", "\\|")} |"
    }
    return rows
}
