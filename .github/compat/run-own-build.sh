#!/usr/bin/env bash
# Runs a Cucumber project's own Maven build twice, its files unchanged: on Cucumber, then on PickleFlow through the
# PickleFlowSwap core extension, and compares each scenario's status, module by module.
set -euo pipefail

if [ "$#" -lt 4 ] || [ "$#" -gt 6 ]; then
  echo "Usage: $0 <name> <repo-url> <commit> <modules> [skipped-modules] [maven-arguments]" >&2
  echo "  modules: the modules whose scenarios are compared, comma-separated" >&2
  echo "  skipped-modules: modules left on Cucumber, such as those running Cucumber's CLI or TestNG runner" >&2
  exit 2
fi

NAME="$1"
REPO_URL="$2"
COMMIT="$3"
MODULES="$4"
SKIPPED="${5:-}"
MAVEN_ARGUMENTS="${6:-}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
KNOWN="${SCRIPT_DIR}/targets/${NAME}-known-differences.txt"
VERSION="${PICKLEFLOW_VERSION:-$(grep -E '^version=' "${REPO_ROOT}/gradle.properties" | head -n 1 | cut -d'=' -f2-)}"
WORK_DIR="$(mktemp -d "${TMPDIR:-/tmp}/pickleflow-own-build-${NAME}-XXXXXX")"
REPORT_DIR="${REPO_ROOT}/build/compat-reports/${NAME}"

# Cucumber's report of a module: its suite's own, or else the one the baseline asks every module for (a suite's own
# plugin setting wins over that system property, and Cucumber's CLI run by a module's tests may write it partly)
cucumber_report() {
  local module="$1"
  if [ -f "${WORK_DIR}/cucumber/${module}/target/cucumber.json" ]; then
    echo "${WORK_DIR}/cucumber/${module}/target/cucumber.json"
  else
    echo "${WORK_DIR}/cucumber/${module}/target/cucumber-baseline.json"
  fi
}

finish() {
  mkdir -p "${REPORT_DIR}"
  IFS=',' read -r -a modules <<< "${MODULES}"
  for module in "${modules[@]}"; do
    mkdir -p "${REPORT_DIR}/${module}"
    cp "$(cucumber_report "${module}")" "${REPORT_DIR}/${module}/cucumber.json" 2>/dev/null || true
    cp "${WORK_DIR}/pickleflow/${module}/target/pickleflow-cucumber.json" "${REPORT_DIR}/${module}/pickleflow.json" \
      2>/dev/null || true
  done
  cp "${WORK_DIR}"/*.log "${REPORT_DIR}/" 2>/dev/null || true
  rm -rf "${WORK_DIR}"
}
trap finish EXIT

echo "=== [${NAME}] Fetching ${REPO_URL} at ${COMMIT} ==="
git init -q "${WORK_DIR}/repo"
git -C "${WORK_DIR}/repo" fetch -q --depth 1 "${REPO_URL}" "${COMMIT}"
git -C "${WORK_DIR}/repo" checkout -q FETCH_HEAD

echo "=== [${NAME}] Building the PickleFlowSwap Maven extension ==="
MAVEN_HOME="$(mvn -v | sed -n 's/^Maven home: //p')"
mkdir -p "${WORK_DIR}/extension/classes"
javac --release 17 -nowarn -cp "${MAVEN_HOME}/lib/*" -d "${WORK_DIR}/extension/classes" \
  "${SCRIPT_DIR}/maven-extension/src/io/github/pickleflow/compat/maven/PickleFlowSwap.java"
cp -R "${SCRIPT_DIR}/maven-extension/resources/." "${WORK_DIR}/extension/classes/"
EXTENSION="${WORK_DIR}/extension/pickleflow-swap.jar"
jar --create --file "${EXTENSION}" -C "${WORK_DIR}/extension/classes" .

# Each build goes on past failing tests and modules: the comparison, not the build's own result, decides
read -r -a extra <<< "${MAVEN_ARGUMENTS}"
build() {
  local dir="$1"
  shift
  cp -R "${WORK_DIR}/repo" "${WORK_DIR}/${dir}"
  (cd "${WORK_DIR}/${dir}" && mvn -B -ntp -fae test -Dmaven.test.failure.ignore=true ${extra[@]+"${extra[@]}"} "$@") > "${WORK_DIR}/${dir}.log" 2>&1 || true
  grep -E '^\[(INFO|ERROR)\] .* (SUCCESS|FAILURE|SKIPPED)( |$)' "${WORK_DIR}/${dir}.log" || true
}

echo "=== [${NAME}] Running its build on Cucumber ==="
build cucumber "-Dcucumber.plugin=json:target/cucumber-baseline.json"

echo "=== [${NAME}] Running its build on PickleFlow ${VERSION} ==="
build pickleflow \
  "-Dmaven.ext.class.path=${EXTENSION}" \
  "-Dpickleflow.version=${VERSION}" \
  "-Dpickleflow.compat.skip=${SKIPPED}" \
  "-Dsurefire.excludeJUnit5Engines=cucumber,junit-platform-suite" \
  "-Dpickleflow.query=not @ignore" \
  "-Dpickleflow.reporting.cucumber-json.file=target/pickleflow-cucumber.json"

echo "=== [${NAME}] Comparing each scenario's status ==="
COMPARE_ARGS=()
if [ -f "${KNOWN}" ]; then
  COMPARE_ARGS+=(--known "${KNOWN}")
fi
IFS=',' read -r -a modules <<< "${MODULES}"
for module in "${modules[@]}"; do
  COMPARE_ARGS+=("${module}" "$(cucumber_report "${module}")" \
    "${WORK_DIR}/pickleflow/${module}/target/pickleflow-cucumber.json")
done
python3 "${SCRIPT_DIR}/compare-scenario-status.py" "${COMPARE_ARGS[@]}"
