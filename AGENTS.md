# 2π Gradle/Java conventions agent route

Use the project-owned [`twopi-java-gradle` skill](skills/twopi-java-gradle/SKILL.md) when creating or repairing a
consumer build.

Read the [README](README.md). Run the checks and a representative consuming build.
Keep the plugin focused on Gradle build, analysis, documentation, and test configuration.

The JavaDoc baseline lets existing code adopt the check incrementally, not permission for new undocumented code. A changed
baseline requires inspecting the generated declaration report and may only preserve or reduce the
existing set.
