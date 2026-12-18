# Dependency audit coverage

`node tools/ci/dependency_audit.mjs --check` compares the version-catalog library declarations with the existing 51-coordinate lock. It does not resolve the dependency graph. The scheduled `--osv` queries only that catalog set unless a resolved export is explicitly supplied.

To produce a current offline app graph without compiling the app, first run this after other Gradle builds have finished (replace the output argument with an absolute writable path):

```text
./gradlew -I tools/ci/export_resolved_dependencies.gradle :app:exportResolvedAudit --offline --no-daemon --no-configuration-cache -PauditOutput=/absolute/path/app-resolved.json
```

The app export records the selected Maven components for `debugRuntimeClasspath`, `releaseRuntimeClasspath`, and `debugAndroidTestRuntimeClasspath`, plus the main build's buildscript classpaths. It also records SHA-256, size, and LFS-pointer status for local JAR/AAR and JNI inputs. Run a separate export for the included build's compile and runtime classpaths:

```text
./gradlew -p build-logic -I /absolute/path/to/repo/tools/ci/export_resolved_dependencies.gradle :convention:exportResolvedAudit --offline --no-daemon --no-configuration-cache -PauditOutput=/absolute/path/convention-resolved.json
```

Selected components include constraints and platform dependencies, so the app export is an over-approximation of what reaches the APK. Plugin implementation paths and wrapper JARs identify build inputs, not their complete vulnerabilities or provenance.

Compare the resolved Maven set with the existing catalog lock:

```text
node tools/ci/dependency_audit.mjs --resolved /absolute/path/app-resolved.json --check --json
```

Exit 1 means at least one selected coordinate is absent from the catalog lock or resolved at a different version; it does not mean a vulnerability was found. No resolved lock is generated or updated. The existing `--update` applies only to the catalog and cannot be combined with `--resolved`.

A resolved OSV scan is explicit and requires network access:

```text
node tools/ci/dependency_audit.mjs --resolved /absolute/path/app-resolved.json --osv --json
```

The OSV query covers the Maven coordinates and exact versions from the selected export, including that build's buildscript classpaths. To cover the included build too, run the same query separately with `convention-resolved.json`. Local JAR/AAR contents, native binaries and model files need separate evidence. File hashes identify bytes. The command rejects incomplete exports and missing, truncated, malformed, or paginated OSV responses, including under `--report-only`.

Offline tests: `node --test tools/ci/dependency_audit.test.mjs`. They use a mocked OSV response and never contact OSV.

### 2026-12-06 local baseline

The complete OSV response for the 344 app-export Maven coordinate/version pairs contained 50 unique advisory IDs across 14 pairs. Each matched pair was present in a buildscript classpath and absent from this export's debug, release, and Android test runtime configurations. The separate convention export returned one advisory ID across 2 of 58 pairs. Both matches were Kotlin Gradle plugin versions 2.0.21 and 2.2.21.

Kotlin Gradle plugin 2.2.21 matched GHSA-r937-wjx7-w2jp. The upstream change hardens KAPT incremental-cache deserialization. The project uses KSP and no KAPT plugin or tasks were found in the audited build, so this is a build dependency finding with the affected path unobserved locally. [Advisory](https://github.com/advisories/GHSA-r937-wjx7-w2jp) · [Upstream change](https://github.com/JetBrains/kotlin/commit/bf51df665b458fda7c3eaf436c4d88dc119d7ec6)

Two known local package versions were queried separately. The vendored Java Bouncy Castle 1.83 coordinate matched five advisories. Android removed the J-PAKE implementation in `9195ce02b` and now uses LocalSend with platform JCA/TLS. The leftover JAR dependency was removed from the Android build. The old file stays available for the historical protocol tools. The separately queried ONNX Runtime Android 1.22.0 coordinate had zero matching IDs in this response. The coordinate queries do not establish the security of local archives or native binaries.
