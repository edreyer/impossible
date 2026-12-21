#!/usr/bin/env bash
# Checks what publishToMavenLocal produced: every module publishes every target with a
# POM, a sources jar and a javadoc jar, which Maven Central requires. The root artifact of each
# module carries the Dokka HTML docs; every per-target javadoc jar holds only a README that
# points to them. The JVM-only impossible-jackson module has one artifact, no target suffix,
# and the full docs.
set -euo pipefail

version="$1"
repo="${HOME}/.m2/repository/io/liquidsoftware"
targets=("" -jvm -js -wasm-js -macosarm64 -iosarm64 -iossimulatorarm64)
status=0

check() {
  local module="$1" target="$2"
  dir="${repo}/${module}${target}/${version}"
  base="${dir}/${module}${target}-${version}"
  for file in "${base}.pom" "${base}-sources.jar" "${base}-javadoc.jar"; do
    if [[ ! -f "${file}" ]]; then
      echo "Missing ${file#"${repo}/"}"
      status=1
    fi
  done
  # unzip lists only the matching member and exits non-zero when there is none. Piping the
  # listing into `grep -q` instead fails under pipefail: grep exits at the first match, unzip
  # dies of SIGPIPE on a large listing, and a full jar reads as empty.
  # The root artifact (no target suffix) has the full docs; a per-target one has the README.
  local expected='*index.html'
  [[ -n "${target}" ]] && expected='README.md'
  if [[ -f "${base}-javadoc.jar" ]] && ! unzip -l "${base}-javadoc.jar" "${expected}" > /dev/null 2>&1; then
    echo "No ${expected} in javadoc jar ${base#"${repo}/"}-javadoc.jar"
    status=1
  fi
  if [[ -f "${base}.pom" ]] && ! grep -q '<description>.\+</description>' "${base}.pom"; then
    echo "No description in ${base#"${repo}/"}.pom"
    status=1
  fi
}

for module in impossible impossible-testing impossible-serialization; do
  for target in "${targets[@]}"; do
    check "${module}" "${target}"
  done
done
check impossible-jackson ""

# JS and Wasm consumers need the time zone data that TimeZoneId loads at runtime. The Kotlin
# Gradle plugin reads a library's npm dependencies from the package.json inside its klib.
for target in -js -wasm-js; do
  klib="${repo}/impossible${target}/${version}/impossible${target}-${version}.klib"
  # Capture first instead of piping into grep -q, for the pipefail reason given above.
  manifests="$(unzip -p "${klib}" '*package.json' 2> /dev/null || true)"
  if [[ "${manifests}" != *'"@js-joda/timezone"'* ]]; then
    echo "No @js-joda/timezone npm dependency in impossible${target}-${version}.klib"
    echo "package.json found in the klib: ${manifests:-none}"
    status=1
  fi
done

if [[ ${status} -eq 0 ]]; then
  echo "Every publication of each module is complete."
fi
exit ${status}
