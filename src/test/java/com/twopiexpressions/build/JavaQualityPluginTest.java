// SPDX-FileCopyrightText: 2026 The Gradle Java Conventions Authors
//
// SPDX-License-Identifier: Apache-2.0

package com.twopiexpressions.build;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class JavaQualityPluginTest {

    @TempDir
    Path project;

    @BeforeEach
    void configureConsumer() throws IOException {
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name = 'standalone-consumer'\n");
        Files.writeString(project.resolve("build.gradle"), """
            plugins {
                id 'com.2pi-expressions.java-quality'
            }
            """);
    }

    @Test
    void analyzesAConsumerWithoutSiblingsOrACatalog() throws IOException {
        writeExample("return base;");

        final String output = runner().build().getOutput();

        assertTrue(output.contains(":pmdMain"), output);
        assertTrue(Files.isRegularFile(project.resolve("build/java-quality/profiles/errorprone.cfg")));
        assertTrue(Files.isRegularFile(project.resolve("build/java-quality/profiles/pmd.xml")));
    }

    @Test
    void acceptsAnAliasFromTheConsumersCatalog() throws IOException {
        final Path catalog = Files.createDirectories(project.resolve("gradle")).resolve("libs.versions.toml");
        Files.writeString(catalog, """
            [libraries]
            jspecify = "org.jspecify:jspecify:1.0.0"
            """);
        writeExample("return base;");

        final String output = runner().build().getOutput();

        assertTrue(output.contains(":pmdMain"), output);
    }

    @Test
    void rejectsAnUnassessedFindingInAStandaloneConsumer() throws IOException {
        writeExample("int count = base; return count;");

        final String output = runner().buildAndFail().getOutput();

        assertTrue(output.contains("LocalVariableCouldBeFinal"), output);
    }

    private void writeExample(final String declaration) throws IOException {
        final Path directory = Files.createDirectories(project.resolve("src/main/java/example"));
        Files.writeString(
            directory.resolve("Example.java"),
            """
            package example;

            /** Example for the consumer build. */
            public final class Example {
                final int base;

                /** Creates a counter with a fixed value. */
                public Example() {
                    base = 3;
                }

                /**
                 * Returns a fixed count.
                 *
                 * @return the example count
                 */
                public int count() {
                    %s
                }
            }
            """.formatted(declaration)
        );
    }

    private GradleRunner runner() {
        final var arguments = new ArrayList<>(List.of("--no-configuration-cache", "pmdMain"));
        final var environment = new HashMap<>(System.getenv());
        final String offlineCache = System.getProperty("twopi.test.offlineDependencyCache");
        if (offlineCache != null) {
            arguments.add("--offline");
            environment.put("GRADLE_RO_DEP_CACHE", offlineCache);
        }
        return (
            GradleRunner.create()
            .withProjectDir(project.toFile())
            .withTestKitDir(project.resolve("testkit").toFile())
            .withEnvironment(environment)
            .withPluginClasspath()
            .withArguments(arguments)
        );
    }
}
