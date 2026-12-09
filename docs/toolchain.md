# Build a Java tool from source

Install JDK 25, point `JAVA_HOME` at it, and confirm that `java -version` reports version 25. Use the checked-in
Gradle wrapper from the tool's repository. Its first run needs access to Maven Central and the Gradle Plugin Portal.

Check out the tool and the checkouts named in its source build instructions as ordinary directories with
the same parent and the exact repository names.
A missing included build or version catalog on the first run usually means a prerequisite is absent or named
differently. Verify the listed paths beside the checkout, then run the command again.

## Build a native executable

Install a GraalVM Community Edition distribution for Java 25 with Native Image, the platform C toolchain, and UPX.
On Linux the compiler also needs the zlib development headers. Put `upx` on `PATH` and make GraalVM visible to
Gradle's Java toolchain discovery. Verify the installation with `native-image --version` and `upx --version`.

Run the command and native test tasks named by the tool's README. A native build must produce a standalone
executable. Run it with `--help` and then on a representative input on each platform you plan to distribute it for.
