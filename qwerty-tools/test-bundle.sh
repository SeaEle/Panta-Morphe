#!/usr/bin/env bash
# Run the compiled extension and JUnit tests in Linux or WSL. No ADB access.
set -euo pipefail
cd "$(dirname "$0")/.."
root="$PWD"
runtime="$root/qwerty-tools/build/test-runtime"
if [[ ! -d "$runtime/test" ]]; then
  echo "First run gradle -p qwerty-tools testBundle jar" >&2
  exit 1
fi
opts=(-Drobolectric.enabledSdks=28,30,34)
if [[ -n "${MESH_REPLAY:-}" ]]; then
  opts+=("-Dmesh.replay=$(realpath "$MESH_REPLAY")" "-Dmesh.samples=${MESH_SAMPLES:-200}")
fi
if [[ -n "${MESH_FIT_REPLAY:-}" ]]; then
  opts+=("-Dmesh.fitReplay=$(realpath "$MESH_FIT_REPLAY")" "-Dmesh.samples=${MESH_SAMPLES:-300}" "-Dmesh.fitSeed=${MESH_FIT_SEED:-512779}")
fi
if [[ -n "${ROBOLECTRIC_SDK_DIR:-}" ]]; then
  opts+=(-Drobolectric.offline=true "-Drobolectric.dependency.dir=$ROBOLECTRIC_SDK_DIR")
else
  opts+=(-Drobolectric.dependency.repo.url=https://repo.maven.apache.org/maven2)
fi
cd extensions/panta-extension
tests=()
for t in src/test/java/dev/mozkey/bridge/*Test.java; do
  tests+=("dev.mozkey.bridge.$(basename "$t" .java)")
done
if [[ $# -gt 0 ]]; then tests=("$@"); fi
exec "${JAVA_HOME:+$JAVA_HOME/bin/}java" -Xmx1350m -XX:ActiveProcessorCount=3 \
  -Duser.language=en -Dfile.encoding=UTF-8 "${opts[@]}" \
  "-Dqwerty.dict=$root/patches/src/main/resources/panta/meltype/meltype_dict.zip" \
  -cp "$runtime/main:$runtime/test:$runtime/lib/*" org.junit.runner.JUnitCore "${tests[@]}"
