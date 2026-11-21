#!/usr/bin/env bash
#
# scripts/build/package-image.sh - build the service image from a CLEAN commit
# and tag it with that commit's short SHA (Phase 13 package step).
#
# Reproduces the recorded manual build (Dockerfile header,
# phase-12/HANDOFF.md decision 4). There is no assembly plugin:
#   1. sbt compiles and exports services/Runtime/fullClasspath;
#   2. each ScholarChain module's classes directory becomes dist/lib/sc-<module>.jar,
#      and every third-party jar on the classpath is copied beside them;
#   3. `docker build` with the repository root as context (.dockerignore keeps it to dist/).
#
# IMMUTABLE TAGS: the tag is the HEAD short SHA, so the image must be built from
# exactly that commit. A dirty tracked tree is refused, because an image built
# from uncommitted code would carry a SHA that does not describe it.
#
# It makes NO AWS calls. Pushing to ECR is a separate, human-run step, printed
# at the end.
#
# Checks before success:
#   - sc-services.jar contains logback.xml (Phase 15 logging fix);
#   - every module jar is non-empty;
#   - the image's /app/lib lists the same jar count as dist/lib.
#
# Requires: JDK 17 at $HOME/.local/share/scholarchain/toolchain/jdk17, sbt, docker, git, jar
#
# Usage: scripts/build/package-image.sh [--image-name scholarchain-dev-runner]
#
# Exit: 0 on success, 1 on a build or check failure, 2 on usage or dirty tree.

set -euo pipefail

readonly MARKER_START="PACKAGE_IMAGE_START"
readonly MARKER_EXIT="PACKAGE_IMAGE_EXIT"
finish() { local rc=$?; echo "${MARKER_EXIT}=${rc}"; exit "${rc}"; }
trap finish EXIT

IMAGE_NAME="scholarchain-dev-runner"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --image-name) [ "$#" -ge 2 ] || { echo "ERROR: --image-name needs a value" >&2; exit 2; }; IMAGE_NAME="$2"; shift 2 ;;
    -h|--help) sed -n '2,31p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "ERROR: unknown argument: $1" >&2; exit 2 ;;
  esac
done
[[ "${IMAGE_NAME}" =~ ^[a-z0-9][a-z0-9._-]*$ ]] || { echo "ERROR: invalid --image-name" >&2; exit 2; }

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd -P)"
cd -- "${ROOT}"
export JAVA_HOME="${HOME}/.local/share/scholarchain/toolchain/jdk17"
export PATH="${JAVA_HOME}/bin:${HOME}/.local/bin:${PATH}"
for tool in sbt docker git jar; do
  command -v "${tool}" >/dev/null 2>&1 || { echo "ERROR: ${tool} not found on PATH" >&2; exit 2; }
done

echo "${MARKER_START}"
# Everything that can reach the image: module sources and resources (tracked or
# NEW untracked files, such as a resource that is compiled in), the build
# definition, and the Dockerfile. Untracked files count, because sbt compiles
# them into the classes directories that become sc-*.jar.
IMAGE_INPUTS=(modules project build.sbt Dockerfile .dockerignore)
if [ -n "$(git status --porcelain --untracked-files=all -- "${IMAGE_INPUTS[@]}")" ]; then
  echo "ERROR: image inputs have uncommitted or untracked changes; commit first so the image tag names the code it contains" >&2
  git status --short --untracked-files=all -- "${IMAGE_INPUTS[@]}" >&2
  exit 2
fi
SHA="$(git rev-parse --short=7 HEAD)"
echo "COMMIT ${SHA} $(git log -1 --format=%s)"

CP="$(sbt -Dsbt.log.noformat=true "services/compile" "export services/Runtime/fullClasspath" < /dev/null 2>/dev/null | tail -1)"
case "${CP}" in
  /*) ;;
  *) echo "ERROR: could not export the runtime classpath" >&2; exit 1 ;;
esac

rm -rf dist/lib
mkdir -p dist/lib
MODULES=0; DEPS=0
IFS=':' read -r -a ENTRIES <<< "${CP}"
for entry in "${ENTRIES[@]}"; do
  if [ -d "${entry}" ]; then
    # .../modules/<module>/target/scala-*/classes -> sc-<module>.jar
    module="$(printf '%s' "${entry}" | sed -n 's#.*/modules/\([^/]*\)/target/.*#\1#p')"
    [ -n "${module}" ] || { echo "ERROR: unexpected classes directory: ${entry}" >&2; exit 1; }
    jar --create --file "dist/lib/sc-${module}.jar" -C "${entry}" .
    [ -s "dist/lib/sc-${module}.jar" ] || { echo "ERROR: empty module jar sc-${module}.jar" >&2; exit 1; }
    MODULES=$((MODULES + 1))
  elif [ -f "${entry}" ]; then
    cp -- "${entry}" dist/lib/
    DEPS=$((DEPS + 1))
  else
    echo "ERROR: classpath entry does not exist: ${entry}" >&2; exit 1
  fi
done
echo "DIST modules=${MODULES} dependencies=${DEPS} files=$(ls dist/lib | wc -l)"

jar --list --file dist/lib/sc-services.jar | grep -qx 'logback.xml' ||
  { echo "ERROR: sc-services.jar has no logback.xml; the DEBUG credential-logging fix would be missing" >&2; exit 1; }
echo "CHECK logback.xml present in sc-services.jar"

docker build --quiet -t "${IMAGE_NAME}:${SHA}" . > /dev/null
IMAGE_JARS="$(docker run --rm --entrypoint sh "${IMAGE_NAME}:${SHA}" -c 'ls /app/lib | wc -l' | tr -d ' ')"
[ "${IMAGE_JARS}" = "$(ls dist/lib | wc -l | tr -d ' ')" ] ||
  { echo "ERROR: image has ${IMAGE_JARS} jars, dist/lib has $(ls dist/lib | wc -l)" >&2; exit 1; }
echo "IMAGE ${IMAGE_NAME}:${SHA} id=$(docker image inspect --format '{{.Id}}' "${IMAGE_NAME}:${SHA}") jars=${IMAGE_JARS}"

cat <<EOF
NEXT (human; writes to ECR):
  export DOCKER_CONFIG=/tmp/dockercfg; mkdir -p "\$DOCKER_CONFIG"
  aws ecr get-login-password --region us-east-2 --profile scholarchain-deploy | docker login --username AWS --password-stdin 183691668206.dkr.ecr.us-east-2.amazonaws.com
  docker tag ${IMAGE_NAME}:${SHA} 183691668206.dkr.ecr.us-east-2.amazonaws.com/${IMAGE_NAME}:${SHA}
  docker push 183691668206.dkr.ecr.us-east-2.amazonaws.com/${IMAGE_NAME}:${SHA}
  then deploy with -var image_tag=${SHA}
EOF
