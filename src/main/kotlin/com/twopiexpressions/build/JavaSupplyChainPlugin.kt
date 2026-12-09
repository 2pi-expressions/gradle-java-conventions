// SPDX-FileCopyrightText: 2026 The Gradle Java Conventions Authors
//
// SPDX-License-Identifier: Apache-2.0

package com.twopiexpressions.build

import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Applies one root-owned CycloneDX inventory to a complete Java build.
 *
 * <p>The upstream plugin registers a direct SBOM for every contributing project and one aggregate SBOM at the
 * project where it is applied. Applying this convention anywhere except the Gradle root would create overlapping,
 * misleading aggregate boundaries.</p>
 */
class JavaSupplyChainPlugin : Plugin<Project> {
    /**
     * Installs aggregate/direct CycloneDX generation and makes the aggregate inventory part of ordinary checking.
     *
     * @param project Gradle root receiving the convention
     *
     * @throws GradleException when applied below the Gradle root
     */
    override fun apply(project: Project) {
        if (project != project.rootProject) {
            throw GradleException("com.2pi-expressions.java-supply-chain must be applied to the root project")
        }

        project.pluginManager.apply("org.cyclonedx.bom")

        val aggregate = project.tasks.named("cyclonedxBom") {
            group = "reporting"
            description = "Generates direct and aggregate CycloneDX dependency and license inventories."
        }
        project.tasks.register("dependencyInventory") {
            group = "reporting"
            description = "Generates the complete CycloneDX dependency and license inventory for this build."
            dependsOn(aggregate)
        }
        project.tasks.matching { it.name == "check" }.configureEach {
            dependsOn(aggregate)
        }
    }
}
