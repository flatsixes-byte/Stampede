#!/bin/sh
# Builds the framework (if needed) and runs the sample stress configuration,
# which drives the dependency-free SleepTester.
#
#   ./run-sample.sh                      # sample config
#   ./run-sample.sh -s my-config.xml     # any StressTestMain arguments
#
# With -s, the setup and test files in the config are listed before the run.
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

# list the setup and test files the stress config will run
config=""
prev=""
for arg in "$@"; do
  [ "$prev" = "-s" ] && config="$arg"
  prev="$arg"
done
if [ -n "$config" ] && [ -f "$config" ]; then
  echo "stress config: $config"
  sed -e '/<!--/d' "$config" \
    | sed -n -e 's|.*<setup-location>\(.*\)</setup-location>.*|  setup: \1|p' \
             -e 's|.*<test-location>\(.*\)</test-location>.*|  test:  \1|p' \
    | sed 's|\${STRESS_HOME}/||'
fi
exec java -DSTRESS_HOME="$STRESS_HOME" -jar "$JAR" "$@"
