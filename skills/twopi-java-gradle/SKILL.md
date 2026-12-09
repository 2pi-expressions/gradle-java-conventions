---
name: twopi-java-gradle
description: Apply and evolve the shared 2π Java/Gradle build, quality, documentation, Humanizer and supply-chain conventions.
---

# 2π Java and Gradle conventions

Use this skill when creating, upgrading or repairing a maintained 2π Java build.

Start with the Gradle Java Conventions `README.md` and the consuming project's build and test policy.

## Build rules

- Use the checked-in Gradle wrapper. Do not add Maven builds or Maven wrappers.
- Apply the shared convention plugins for JSpecify, analysis, JavaDoc, Humanizer and dependency inventory.
- Keep unit and end-to-end suites separately runnable. Do not use mocking frameworks.
- Combine test coverage across recorded executions and count overlap once. Name the contributing test kinds and suites in the
  report and generator, including optional recordings. Choose the smallest test boundary that can faithfully
  exercise the behavior. Use real values and tested implementations of declared boundaries. Follow the coverage
  review instructions in the Gradle Java Conventions README.
- Make non-signal quality findings fail their owning task and the ordinary aggregate gate.
- Generate source and reports under Gradle build directories. Do not commit parser/compiler-generated Java.
- Preserve exact artifact/build identity and generate runtime version information from the build.
- Use picocli for Java CLIs and CLI-launched GUIs; do not create a handwritten argument parser or expose picocli
  types from a reusable library API.
- Apply `com.2pi-expressions.java-native-cli` to every Java CLI and CLI-launched GUI. Qualify the explicit
  `nativeCompile` and `nativeTest` tasks under an open GraalVM toolchain on each supported platform; do not make an
  unavailable native toolchain break the ordinary JVM `check` lifecycle or accept fallback images. The convention
  builds the executable with `-Os` and compresses it with UPX; keep that, and show both JVM and native build-and-run
  commands in the module README.
- Expose interfaces from Java APIs/SPIs and return them from factories. Keep implementation classes package-visible
  or private. A public class requires a documented strong reason that an interface cannot carry the contract,
  normally a deliberate client-subclassing contract or a Java-mandated type form.

## Validate changes

After changing these conventions, run their checks and one representative consumer build.

