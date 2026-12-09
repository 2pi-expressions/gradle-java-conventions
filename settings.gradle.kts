// SPDX-FileCopyrightText: 2026 The Gradle Java Conventions Authors
//
// SPDX-License-Identifier: Apache-2.0

pluginManagement {
    includeBuild("../gradle-build-identity")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

includeBuild("../java-quality-gates") {
    name = "twopi-java-quality-gates"
}

rootProject.name = "twopi-gradle-java-conventions"
