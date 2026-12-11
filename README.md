# 2π Gradle Java Conventions

[![License](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)
[![Build checks](https://github.com/2pi-expressions/gradle-java-conventions/actions/workflows/check.yml/badge.svg)](https://github.com/2pi-expressions/gradle-java-conventions/actions/workflows/check.yml)
[![Gradle Plugin Portal](https://img.shields.io/gradle-plugin-portal/v/com.2pi-expressions.java-quality?label=Gradle%20Plugin%20Portal)](https://plugins.gradle.org/plugin/com.2pi-expressions.java-quality)

A Java build should check the same things locally and in continuous integration. This build supplies reusable
Gradle plugins for the checks the 2π Java projects share, including compiler warnings, documentation, static
analysis, and dependency inventories. One project can adopt those checks without copying the setup from another.

Start with the [development setup](#development-setup). Apply the required conventions to a Java build and run its Gradle check.

## Give coding agents the same checks as CI

Use the shared `check` task as feedback after an agent changes a module. The same compiler, analyzer, and
documentation rules apply locally and in continuous integration. If a check fails, the module report names the
rule and source so the agent can investigate the code under the project's shared policy.
[Java and Gradle agent skill](skills/twopi-java-gradle/SKILL.md)

## What the convention plugins configure

The `com.2pi-expressions.java-quality` plugin configures Java 25 builds and supplies:

- Java 25 compilation with enabled javac warnings promoted to errors, with processing warnings disabled;
- Error Prone, JSpecify, PMD and maximum-effort non-experimental SpotBugs;
- defensive-final-local enforcement;
- reproducible archives and JUnit Platform defaults;
- JaCoCo instrumentation;
- public/private JavaDoc validation;
- an exact undocumented-declaration ratchet for adopting the check in existing code; and
- an analyzer-standing gate that fails blocking findings, new unassessed signals, and stale signal baselines.

Individual PMD and SpotBugs tasks verify the report they just produced and fail for blocking findings or new
unassessed signals. The aggregate standing task additionally rejects stale entries after seeing the module's
complete analyzer-report set. Analyzer `ignoreFailures` settings are therefore report-collection transport, never
successful build standing.

An `@Override` in an anonymous class can rely on the inherited contract. Use source Javadoc when the override
has a local rationale or qualification. The declared-member ratchet still requires documentation for members
introduced by the anonymous class.

The `com.2pi-expressions.java-supply-chain` plugin applies the pinned CycloneDX Gradle plugin to one
Gradle root. It generates direct module SBOMs and one aggregate dependency/license inventory from the complete
resolved graph, exposes the `dependencyInventory` task, and makes aggregate generation part of ordinary `check`.
Outputs are written below `build/reports/cyclonedx/`; they are generated evidence and are not committed. The SBOM
retains every license reported by dependency metadata, including multiple entries and unknowns. Generation is an
inventory, not a legal interpretation, license approval, vulnerability scan, or claim that metadata stated
whether several licenses are alternatives or cumulative obligations.

The dependency catalog and Gradle wiring live here. The quality plugin applies the analyzer profiles and verifies their reports.

The quality convention gives source sets that use `@PackageAccess` a compile-only annotation dependency and
configures its processor. Gradle substitutes the sibling annotation project for the `0.0.0-local` selector
when the project is present as an included build.

Java command-line and CLI-launched GUI modules use picocli. The shared catalog owns both the runtime and
optional code-generator coordinates; ordinary libraries do not depend on picocli. Apply
`com.2pi-expressions.java-native-cli` to expose the official GraalVM Native Build Tools tasks. The convention asks
Gradle for a JDK that can build native images and allows no fallback image. `nativeCompile` optimizes the application
executable for size (`-Os`), and UPX compresses it in place. `-Ptwopi.native.compression=none` skips compression,
and `-Ptwopi.native.upx=PATH` names the UPX executable. Native compilation remains an explicit platform gate rather
than part of ordinary `check`. See the [native toolchain setup](docs/toolchain.md#build-a-native-executable).

Public factories return capability interfaces. Keep implementation classes hidden unless an extension contract
or Java-mandated form requires their public visibility.

## Report test coverage in Markdown

The following source-checkout script is maintained for the tool family's contributor builds. The
published convention plugins provide the standard Java checks and native build tasks.

Set `coverageReviewTask` to the JaCoCo report task and `coverageReviewSuites` to a map of actual test kinds to their
contributing suites or commands. Declare relevant omissions in `coverageReviewExclusions`. Apply the shared
`coverage-review.gradle.kts` script to render this evidence before the totals in Markdown and on the JaCoCo HTML
overview. The native report task also writes `coverage-evidence.md` beside its XML for consumers of the raw
data. Use the kind of boundary the suite exercises, even when one `test` task runs several kinds.

Use `coverageReviewImportedRecordings` for a list or provider of same-build execution files. The caller supplies
one `kind=suite` entry per recording in the same order, separated by semicolons. For example, pass
`-PcoverageImportedSuites='Component tests=Parser fixtures;System tests=Packaged CLI'`.
Report generation requires those declarations and validates that the named recordings exist and contain data.
Set `coverageReviewAdditionalEvidence` when optional local evidence is included. The default suite selection uses
the heading *standard test coverage*. Optional runs or imported recordings use *expanded test coverage*.

The gap verifier reads the project's `docs/coverage-gaps.md` ledger by default. Set `coverageReviewLedger` to a
Gradle `RegularFile` to use a different path. For an existing measurement-only report,
set `coverageReviewGaps` to `false` to generate `coverage.md` without gap assessment.
Set `coverageReviewGroups` to a map of area names to sets of JaCoCo package paths, such as `example/app`,
to generate separate measured and reviewed reports. The groups must cover the full package set exactly once.
`renderMeasuredCoverage` writes `coverage.md` directly from JaCoCo. `verifyCoverageGapClassification` then
writes the companion `coverage-gaps.md` with the assessed reasons and actions. Both reports show counts and
percentages for lines and branches. Projects without groups keep the single combined report.
The ordinary `check` renders the report and runs the gap verifier for projects that use it.

### Mark invariants and defensive code

The shared coverage renderer reads standalone comments in the reported Java sources. Use the prefix on
the line immediately before the associated code. Continue its explanation with ordinary line comments.

- `// Invariant: explanation` marks an `assert` statement on its own source lines. Name the earlier guarantee
  and the response that would be necessary without it. Include an assertion message.
- `// Defensive decision: explanation` marks a measured source line devoted entirely to evaluating a defensive
  condition. Its ordinary outcomes count toward the target.
- `// Unreachable defensive path: explanation` marks the first unconditional executable statement of a
  fallback proven unreachable within the supported execution boundary. State the guarantee that makes this
  path unreachable and cite its producer. The report can exclude a branch from a marked decision when its
  compiled destination is this unexecuted entry.
- `// Defensive path: explanation` marks the first unconditional executable line reached only in the fallback.
  Its branches count toward the target. If it executes, the report flags it for review.
- `// Defensive path (expected): explanation` marks a fallback intentionally reached by a test. Identify that
  test or the known stimulus in the comment.
- `// Defensive: explanation` identifies a shared guard. Its outcomes count toward the target.

Run the tests with Java assertions enabled. The raw JaCoCo counters and the branch target use the same recording.
The target excludes individual branches into unexecuted javac assertion failures and proven unreachable
defensive entries. The report lists the excluded outcomes and fails the check if it observes an assertion throw,
including one that was caught. An unexpectedly exercised defensive entry stays in scope and is flagged for
investigation. The report retains outcomes whose compiled destinations it cannot identify.

## Development setup

Source builds use Gradle on JDK 25. Put the required checkouts in one parent directory under these names.

```text
workspace/
    gradle-java-conventions/
    gradle-build-identity/
    java-quality-gates/
```

Check out the sibling repositories listed in [build-inputs.json](build-inputs.json).
[Gradle Build Identity](https://github.com/2pi-expressions/gradle-build-identity) · [Java Quality Gates](https://github.com/2pi-expressions/java-quality-gates)

Run Gradle from the gradle-java-conventions checkout.

[Toolchain setup](docs/toolchain.md)

## Consumer setup

In the Java project's `build.gradle.kts`, apply the quality plugin. Use a version listed on the
[Gradle Plugin Portal](https://plugins.gradle.org/plugin/com.2pi-expressions.java-quality).

```kotlin
plugins {
    id("com.2pi-expressions.java-quality") version "VERSION"
}
```

Run `./gradlew check` to run the configured checks, or `./gradlew verifyAnalyzerStandings` to run the
aggregate PMD and SpotBugs gate. The plugin brings in the Java Quality Gates profiles and report verifier.

The plugins load in Gradle 9.9.1 on Java 17 or newer. The Java quality convention uses a JDK 25
toolchain for compilation and analysis. Set `options.release` to 17 when the application targets Java 17. Analyzer
profiles and default dependency versions come with the plugin. A consumer can
supply matching aliases in its own version catalog to override those defaults.
To require explicit `@PackageAccess` declarations, supply
`-Ptwopi.humanizerAnnotationsVersion=VERSION` or include the annotations source build.
This adds the annotation processor and enables the package-access PMD ruleset. The base PMD
profile accepts ordinary package-access declarations.

The standalone verification tests apply the plugin in a small consumer and
exercise PMD with its bundled profiles. The full conventions also run in
consumer builds that apply them.

## Project layout

The `gradle/` directory supplies the dependency catalog. The `src/main/kotlin/` tree contains the plugins.
Consumer builds exercise the conventions. [Contributor instructions](AGENTS.md)

[License](LICENSE) · [Attribution](NOTICE)

## Behind the project

[How the Gradle Java Conventions came to be](docs/provenance.md)

[Build and release](docs/contributors/releasing.md)
