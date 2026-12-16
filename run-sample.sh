#!/bin/sh
# Builds the framework (if needed) and runs the sample stress configuration,
# which drives the dependency-free SleepTester.
#
#   ./run-sample.sh                      # sample config
#   ./run-sample.sh -s my-config.xml     # any StressTestMain arguments
#
# While it runs:
#   telnet localhost 26666               # control port: status, stats, help, shutdown ...
#   open http://localhost:26669/         # telemetry web page
set -e
STRESS_HOME="$(cd "$(dirname "$0")" && pwd)"
export STRESS_HOME
JAR="$STRESS_HOME/target/stampede-1.0-SNAPSHOT.jar"
if [ ! -f "$JAR" ]; then
  (cd "$STRESS_HOME" && mvn -q -B -DskipTests package)
fi
if [ $# -eq 0 ]; then
  set -- -s "$STRESS_HOME/config/samples/stress-config.xml"
fi
exec java -DSTRESS_HOME="$STRESS_HOME" -jar "$JAR" "$@"
