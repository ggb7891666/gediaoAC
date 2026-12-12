#!/usr/bin/env bash
# Build gediaoAC.jar with a JDK 8 and a Spigot 1.8.8 server jar.
# Override locations:
#   SPIGOT_JAR=/path/to/spigot-1.8.8.jar JDK8=/path/to/jdk8 ./build.sh
set -e
cd "$(dirname "$0")"

JDK8="${JDK8:-${JAVA_HOME:-}}"
SPIGOT_JAR="${SPIGOT_JAR:-$HOME/.m2/repository/org/spigotmc/spigot/1.8.8-R0.1-SNAPSHOT/spigot-1.8.8-R0.1-SNAPSHOT.jar}"

if [ -z "$JDK8" ] || [ ! -x "$JDK8/bin/javac" ]; then
  echo "javac not found at $JDK8/bin/javac" >&2
  exit 1
fi
if [ ! -f "$SPIGOT_JAR" ]; then
  echo "Spigot jar not found at $SPIGOT_JAR" >&2
  exit 1
fi

rm -rf build dist
mkdir -p build/classes dist
"$JDK8/bin/javac" -source 8 -target 8 -encoding UTF-8 -cp "$SPIGOT_JAR" \
  -d build/classes $(find src/main/java -name '*.java')
cp -r src/main/resources/* build/classes/
"$JDK8/bin/jar" cf dist/gediaoAC.jar -C build/classes .
echo "built dist/gediaoAC.jar"
