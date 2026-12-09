// SPDX-FileCopyrightText: 2026 The Gradle Java Conventions Authors
//
// SPDX-License-Identifier: Apache-2.0

package com.twopiexpressions.build

import javax.inject.Inject
import org.graalvm.buildtools.gradle.dsl.GraalVMExtension
import org.graalvm.buildtools.gradle.tasks.BuildNativeImageTask
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.file.RegularFile
import org.gradle.api.plugins.JavaApplication
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.provider.Provider
import org.gradle.jvm.toolchain.JavaToolchainService
import org.gradle.process.ExecOperations

/**
 * Configures a Java command-line or CLI-launched graphical application for GraalVM Native Image.
 *
 * <p>The convention deliberately leaves native compilation out of the ordinary {@code check} lifecycle. A native
 * build requires a local open GraalVM distribution, platform toolchain, UPX and application-specific reachability
 * metadata. The explicit {@code nativeCompile} and {@code nativeTest} tasks own that evidence.</p>
 *
 * <p>The application executable is optimized for size and then compressed in place by UPX, so
 * {@code nativeCompile} leaves the distributable executable at its usual path. The executable unpacks itself on
 * every launch; the project owner accepted that startup cost on 2026-11-25. The {@code nativeTest} image is a test
 * harness, not a distributable, and stays uncompressed.</p>
 */
class JavaNativeCliPlugin : Plugin<Project> {
    /**
     * Applies the application and official GraalVM Native Build Tools plugins with reproducible defaults.
     *
     * @param project consuming command-line or graphical application module
     */
    override fun apply(project: Project) {
        project.pluginManager.apply("application")
        project.pluginManager.apply("org.graalvm.buildtools.native")

        val application = project.extensions.getByType(JavaApplication::class.java)
        val java = project.extensions.getByType(JavaPluginExtension::class.java)
        // Ask Gradle for a JDK that can build native images, so an installed GraalVM is found even when the
        // default JDK, JAVA_HOME and the Gradle JVM belong to another distribution.
        val nativeLauncher = project.extensions.getByType(JavaToolchainService::class.java).launcherFor {
            languageVersion.set(java.toolchain.languageVersion)
            nativeImageCapable.set(true)
        }
        project.extensions.configure(GraalVMExtension::class.java) {
            toolchainDetection.set(true)
            binaries.configureEach { javaLauncher.set(nativeLauncher) }
            binaries.named("main") {
                sharedLibrary.set(false)
                imageName.set(project.provider { application.applicationName })
                buildArgs.addAll(NO_FALLBACK, OPTIMIZE_FOR_SIZE)
            }
        }

        val compression = project.providers.gradleProperty(COMPRESSION_PROPERTY).orElse(UPX_COMPRESSION)
        val upx = project.providers.gradleProperty(UPX_PROPERTY).orElse("upx")
        val services = project.objects.newInstance(ExecServices::class.java)
        project.tasks.withType(BuildNativeImageTask::class.java).configureEach {
            if (name == "nativeCompile") {
                inputs.property(COMPRESSION_PROPERTY, compression)
                inputs.property(UPX_PROPERTY, upx)
                inputs.property("twopi.native.upx.arguments", UPX_ARGUMENTS)
                doLast(UpxCompression(services.execOperations, outputFile, compression, upx))
            }
        }
    }

    /** Gradle services that the compression action needs when the task runs. */
    internal interface ExecServices {
        /** Process launcher for UPX. */
        @get:Inject
        val execOperations: ExecOperations
    }

    /**
     * Compresses the finished application executable in place and verifies the compressed file.
     *
     * @param exec process launcher
     * @param executable executable produced by {@code nativeCompile}
     * @param compression {@code upx} to compress, or {@code none} to keep the executable as linked
     * @param upx UPX command name or path
     */
    private class UpxCompression(
        private val exec: ExecOperations,
        private val executable: Provider<RegularFile>,
        private val compression: Provider<String>,
        private val upx: Provider<String>
    ) : Action<Task> {
        override fun execute(task: Task) {
            when (val mode = compression.get()) {
                NO_COMPRESSION -> {
                    task.logger.lifecycle("Native executable left uncompressed because $COMPRESSION_PROPERTY=none.")
                    return
                }
                UPX_COMPRESSION -> Unit
                else -> throw GradleException(
                    "$COMPRESSION_PROPERTY must be '$UPX_COMPRESSION' or '$NO_COMPRESSION', not '$mode'."
                )
            }
            val file = executable.get().asFile.path
            try {
                exec.exec { commandLine(listOf(upx.get()) + UPX_ARGUMENTS + file) }
            } catch (failure: Exception) {
                throw GradleException(
                    "UPX could not compress $file. Install UPX 4 (for example 'sudo apt install upx-ucl' or " +
                        "'brew install upx'), name its path with -P$UPX_PROPERTY=..., or build an uncompressed " +
                        "executable with -P$COMPRESSION_PROPERTY=$NO_COMPRESSION.",
                    failure
                )
            }
            exec.exec { commandLine(upx.get(), "--test", file) }
        }
    }

    private companion object {
        const val NO_FALLBACK = "--no-fallback"
        const val OPTIMIZE_FOR_SIZE = "-Os"
        const val COMPRESSION_PROPERTY = "twopi.native.compression"
        const val UPX_PROPERTY = "twopi.native.upx"
        const val UPX_COMPRESSION = "upx"
        const val NO_COMPRESSION = "none"

        /** Strongest UPX packing; LZMA gives the smallest file at the cost of slower unpacking at launch. */
        val UPX_ARGUMENTS = listOf("--best", "--lzma", "--no-progress")
    }
}
