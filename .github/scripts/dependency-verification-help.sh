#!/bin/sh
# Prints the dependency-verification procedure when a Gradle build log contains Gradle's
# "Dependency verification failed" text. Prints nothing and exits 0 otherwise.
#
# Usage:  dependency-verification-help.sh <build-log>
# Env:    VERIFICATION_TASKS, VERIFICATION_TASKS_MINIFIED
#                     the Gradle tasks (and flags) of the two regeneration runs. They are
#                     defined once, in the workflow `env` block of ci.yml.
set -u

log=${1:-}
if [ -z "$log" ] || [ ! -f "$log" ]; then
  exit 0
fi

if ! grep -q "Dependency verification failed" "$log"; then
  exit 0
fi

tasks=${VERIFICATION_TASKS:-<VERIFICATION_TASKS of .github/workflows/ci.yml>}
minified=${VERIFICATION_TASKS_MINIFIED:-<VERIFICATION_TASKS_MINIFIED of .github/workflows/ci.yml>}
doc="https://github.com/Kyuri-Labs/kyuri-vault/blob/main/CONTRIBUTING.md#dependency-verification"

cat <<MSG
================================================================================
Dependency verification failed
================================================================================
Gradle found an artifact or plugin whose checksum is missing from, or different
than, gradle/verification-metadata.xml. A workflow never regenerates that file.
A person reviews the change and regenerates it on this branch.

1. Regenerate it locally with an emulator or device ATTACHED (the connected tasks
   resolve configurations that only exist with a device; without one they fail
   with "No connected devices!" and the file is incomplete). Two runs, the same
   tasks as CI; Gradle merges both into the file. --refresh-dependencies makes
   Gradle fetch and record every file, including parent POMs and BOMs already in
   its cache:

   ./gradlew --write-verification-metadata sha256 --refresh-dependencies --continue $tasks
   ./gradlew --write-verification-metadata sha256 --refresh-dependencies --continue $minified

2. Review before committing (git diff gradle/verification-metadata.xml):
   - Every new or changed artifact is the one this pull request intends:
     group, name and version.
   - It comes from the expected repository (Google Maven, Maven Central or the
     Gradle Plugin Portal), not from somewhere else.
   - Gradle only adds entries: delete by hand the ones of versions that left the
     build. A different checksum on an UNCHANGED version means the artifact was
     altered upstream: do not commit it; investigate.

3. Commit the regenerated file on this same branch and push.

Procedure: $doc
================================================================================
MSG
