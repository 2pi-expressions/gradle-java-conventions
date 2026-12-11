# Build and release

The check workflow runs on pull requests, the main branch, and version tags. A tag push runs this
repository’s release job after the checks pass.

Use JDK 25.

Pin each sibling in [build-inputs.json](../../build-inputs.json) to its reviewed Git commit and commit
those pins before computing the tag. Keep the pins on `main` and advance them in reviewed changes.
The release job records the resolved commits with its artifacts.
Tag the pinned Java Quality Gates commit first. The release job selects its version from matching
GitHub tags for that exact commit. Rehearsal and validation accept a rehearsal tag pushed to
GitHub. Publication requires a matching version available from Maven Central.

## Compute the release tag

Run this from the clean checkout of the release commit on the main line. Use a distinct build
ID for each release attempt. The workflow extracts the same build ID from the resulting tag.

```sh
version=$(
  TWOPI_BUILD_AUTHORITY=official TWOPI_BUILD_TRIGGER=on-demand TWOPI_SOURCE_BRANCH=main \
  TWOPI_BUILD_ID="$(date -u +%y%m%d%H%M)" \
    ./gradlew --no-configuration-cache -q properties | sed -n 's/^version: //p'
)
test -n "$version" && printf 'v%s\n' "$version"
```

Create the reported tag at the same commit. The workflow verifies the checkout, branch ancestry
and version before it stages any release files.

## Rehearse or publish

A tag stages an inspectable workflow artifact. The default rehearsal prepares the plugin publication
locally. Set the repository variable `RELEASE_PUBLISH` to `true` for authorized
production tag runs. Set it to `validate` on a separate tag to exercise the publishing services
without making the artifacts public. The validation uses the configured credentials for the
destinations named below. Rehearsal and validation runs each leave their own tag.

With `RELEASE_PUBLISH` set to `true`,
the release job submits the three Java convention plugins to the Gradle Plugin Portal.
Gradle’s Plugin Portal reviews first-time submissions.
[Gradle Plugin Portal publishing](https://docs.gradle.org/current/userguide/publishing_gradle_plugins.html)
The Portal step reads `GRADLE_PUBLISH_KEY` and `GRADLE_PUBLISH_SECRET`.

[Release helper and recovery steps][release-helper]

## Source notices

For this release, use the project authors and the year in [NOTICE](../../NOTICE)
in new SPDX headers for project source. Keep dates already attached to existing
work. Review the first-publication year when publishing new work, and preserve
a file's attribution when moving or renaming it. Keep upstream notices and
licenses with the code they apply to.

[REUSE.toml](../../REUSE.toml) applies repository-level metadata to files whose bytes need to stay
exact, such as formatter fixtures, and files without a suitable comment syntax.
Use the REUSE tool to annotate new source and check a clean source checkout.

```sh
reuse annotate --single-line --year 2026 --copyright "The Gradle Java Conventions Authors" \
    --license Apache-2.0 path/to/new-file.yml
reuse lint
```

[release-helper]: https://github.com/2pi-expressions/gradle-build-identity/blob/main/.github/release.md
