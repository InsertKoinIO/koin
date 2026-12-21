#!/bin/bash
#
# Fails when a Kotlin Multiplatform test source set writes to stderr: anything under
# src/*Test except the JVM and Android ones (commonTest, nativeTest, jsTest, wasmJsTest, ...).
#
# KGP forwards the stdout and stderr of a native, JS or Wasm test process to Gradle on two threads,
# and Gradle's test output store is not thread-safe (KT-84434). Output on stderr can corrupt the
# store and fail the test task while every test passes, with "Multiple entries with same key" or an
# EOFException. See projects/CLAUDE.md.

cd "$(dirname "$0")" || exit 1

# Comment lines are ignored.
hits=$(grep -rnE 'printStackTrace|System\.err|console\.error' --include='*.kt' --exclude-dir=build . \
  | grep -E '/src/[^/]*Test/' \
  | grep -vE '/src/(jvm|android)[^/]*Test/' \
  | grep -vE ':[0-9]+:[[:space:]]*//')

if [ -n "$hits" ]; then
  echo "Test sources must not write to stderr (printStackTrace, System.err, console.error):"
  echo "$hits" | sed 's/^/  /'
  echo
  echo "Native, JS and Wasm test runs corrupt Gradle's test results when a test writes to stderr (KT-84434)."
  echo "Remove the call, or assert on the exception instead of printing it. See projects/CLAUDE.md."
  exit 1
fi

echo "OK: no stderr output in the non-JVM test sources."
