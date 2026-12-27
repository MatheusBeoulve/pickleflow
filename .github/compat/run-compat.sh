#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -lt 4 ] || [ "$#" -gt 8 ]; then
  echo "Usage: $0 <name> <repo-url> <ref> <subdir> [exclude-patterns] [extra-deps] [extra-platforms] [pickleflow-properties]" >&2
  exit 2
fi

NAME="$1"
REPO_URL="$2"
REF="$3"
SUBDIR="$4"
EXCLUDE_PATTERNS="${5:-**/Run*Test.java,**/Run*IT.java}"
EXTRA_DEPS="${6:-}"
EXTRA_PLATFORMS="${7:-}"
PICKLEFLOW_PROPERTIES="${8:-}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
GRADLEW="${REPO_ROOT}/gradlew"

if [ -n "${PICKLEFLOW_VERSION:-}" ]; then
  VERSION="${PICKLEFLOW_VERSION}"
else
  VERSION="$(grep -E '^version=' "${REPO_ROOT}/gradle.properties" | head -n 1 | cut -d'=' -f2-)"
  VERSION="${VERSION:-0.1.0-SNAPSHOT}"
fi

WORK_DIR="$(mktemp -d "${TMPDIR:-/tmp}/pickleflow-compat-${NAME}-XXXXXX")"
REPORT_SRC="${WORK_DIR}/harness/build/test-results/pickleflow/TEST-pickleflow.xml"
CUCUMBER_JSON_SRC="${WORK_DIR}/harness/build/compat/cucumber.json"
PICKLEFLOW_JSON_SRC="${WORK_DIR}/harness/build/compat/pickleflow.json"
REPORT_DEST_DIR="${REPO_ROOT}/build/compat-reports/${NAME}"

# Keeps the JUnit XML and cucumber.json reports of a failed run too, before the work directory goes
finish() {
  mkdir -p "${REPORT_DEST_DIR}"
  if [ -f "${REPORT_SRC}" ]; then
    cp "${REPORT_SRC}" "${REPORT_DEST_DIR}/TEST-pickleflow.xml"
  fi
  if [ -f "${CUCUMBER_JSON_SRC}" ]; then
    cp "${CUCUMBER_JSON_SRC}" "${REPORT_DEST_DIR}/cucumber.json"
  fi
  if [ -f "${PICKLEFLOW_JSON_SRC}" ]; then
    cp "${PICKLEFLOW_JSON_SRC}" "${REPORT_DEST_DIR}/pickleflow.json"
  fi
  rm -rf "${WORK_DIR}"
}
trap finish EXIT

echo "=== [${NAME}] Cloning ${REPO_URL} (${REF}) ==="
git clone --depth 1 --branch "${REF}" "${REPO_URL}" "${WORK_DIR}/repo"

TARGET_DIR="${WORK_DIR}/repo"
if [ -n "${SUBDIR}" ] && [ "${SUBDIR}" != "." ]; then
  TARGET_DIR="${WORK_DIR}/repo/${SUBDIR}"
fi

if [ ! -d "${TARGET_DIR}" ]; then
  echo "ERROR: Subdirectory '${SUBDIR}' not found in ${REPO_URL}" >&2
  exit 1
fi

cp -R "${SCRIPT_DIR}/harness" "${WORK_DIR}/harness"

if [ "${SKIP_CUCUMBER_COMPARE:-0}" = "1" ]; then
  echo "=== [${NAME}] Running PickleFlow against ${TARGET_DIR} (version=${VERSION}) ==="
  "${GRADLEW}" --no-daemon --stacktrace \
    -p "${WORK_DIR}/harness" \
    test \
    "-PpickleflowVersion=${VERSION}" \
    "-PtargetDir=${TARGET_DIR}" \
    "-PexcludeTestPatterns=${EXCLUDE_PATTERNS}" \
    "-PextraTestDeps=${EXTRA_DEPS}" \
    "-PextraPlatforms=${EXTRA_PLATFORMS}" \
    "-PpickleflowProperties=${PICKLEFLOW_PROPERTIES}"

  if [ ! -f "${REPORT_SRC}" ]; then
    echo "ERROR: The harness wrote no report at ${REPORT_SRC}" >&2
    exit 1
  fi

  echo "=== [${NAME}] Compatibility passed. Reports saved to ${REPORT_DEST_DIR} ==="
  exit 0
fi

echo "=== [${NAME}] Running Cucumber then PickleFlow against ${TARGET_DIR} (version=${VERSION}) ==="
"${GRADLEW}" --no-daemon --stacktrace \
  -p "${WORK_DIR}/harness" \
  cucumberTest test \
  "-PpickleflowVersion=${VERSION}" \
  "-PtargetDir=${TARGET_DIR}" \
  "-PexcludeTestPatterns=${EXCLUDE_PATTERNS}" \
  "-PextraTestDeps=${EXTRA_DEPS}" \
  "-PextraPlatforms=${EXTRA_PLATFORMS}" \
  "-PpickleflowProperties=${PICKLEFLOW_PROPERTIES}"

if [ ! -f "${REPORT_SRC}" ]; then
  echo "ERROR: The harness wrote no report at ${REPORT_SRC}" >&2
  exit 1
fi

echo "=== [${NAME}] Comparing cucumber.json from Cucumber and PickleFlow ==="
python3 "${SCRIPT_DIR}/compare-cucumber-json.py" "${CUCUMBER_JSON_SRC}" "${PICKLEFLOW_JSON_SRC}"

echo "=== [${NAME}] Compatibility passed. Reports saved to ${REPORT_DEST_DIR} ==="
