# Releasing

The four modules publish to Maven Central through Sonatype's Central Publisher Portal,
using the `com.gradleup.nmcp.settings` plugin configured in `settings.gradle.kts`. One
upload carries every module and every target.

## Prerequisites

Before the first release, make sure all of the following are true:

- the `io.liquidsoftware` namespace is verified in your account at `https://central.sonatype.com`
- you have generated a Central Portal user token
- you have a working GPG key for signing artifacts
- your public GPG key has been uploaded to a public keyserver

Central docs:

- `https://central.sonatype.org/publish/generate-portal-token/`
- `https://central.sonatype.org/publish/requirements/`
- `https://central.sonatype.org/publish/requirements/gpg/`

## Credentials

Create or update `~/.gradle/gradle.properties`:

```properties
centralPortalUsername=...
centralPortalPassword=...
signing.keyId=...
signing.password=...
signing.secretKeyRingFile=...
```

Signing is only required for the Central upload, so `publishToMavenLocal` works without
a key.

## Release steps

Release from a Mac, which can build and test every target.

1. Ensure the working tree is clean and on `main`.
2. Move the `Unreleased` entries in `CHANGELOG.md` under the new version.
3. Set `VERSION` in `build-logic/src/main/kotlin/ImpossibleBuild.kt`.
4. Run a full local verification build, then check the published files:

   ```bash
   ./gradlew clean build publishToMavenLocal
   scripts/check-publication.sh X.Y.Z
   ```

5. Tag the release:

   ```bash
   git tag vX.Y.Z
   git push origin vX.Y.Z
   ```

6. Upload the release to Central:

   ```bash
   ./gradlew publishAggregationToCentralPortal
   ```

Publication is automatic by default: if the upload validates, Sonatype releases it. To
upload and validate without releasing, pass `USER_MANAGED`, then release or drop the
deployment at `https://central.sonatype.com/publishing/deployments`:

```bash
./gradlew publishAggregationToCentralPortal -PcentralPortalPublishingType=USER_MANAGED
```

To inspect the signed bundle without uploading anything, run `./gradlew nmcpZipAggregation`
and look at `build/nmcp/zip/aggregation.zip`.

## What gets published

Each of `impossible`, `impossible-serialization` and `impossible-testing` publishes a root
artifact with the Gradle module metadata and one artifact per target (`-jvm`, `-js`,
`-wasm-js`, `-macosarm64`, `-iosarm64`, `-iossimulatorarm64`), each with a sources jar and
a javadoc jar. The root artifact's javadoc jar holds the Dokka HTML docs; each per-target
javadoc jar holds only a short README (`config/javadoc-placeholder/README.md`) that points to
them. The JVM-only `impossible-jackson` publishes a single jar with its sources jar and a
javadoc jar holding the full docs. Every artifact is signed, and every file has `.md5` and `.sha1` checksums.

### Central limits

Maven Central limits how many files and how many bytes a namespace may publish each month.
To stay within them, a release publishes the full Dokka docs once per module instead of once
per target, and `gradle.properties` sets
`systemProp.org.gradle.internal.publish.checksums.insecure=true` so Gradle writes only the
`.md5` and `.sha1` checksums Central requires, not the optional `.sha256` and `.sha512` ones.
Check the file count and size of `build/nmcp/zip/aggregation.zip` before uploading a release
that adds a module or a target.
