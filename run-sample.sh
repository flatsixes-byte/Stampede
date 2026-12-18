#!/bin/sh
# Builds the framework (if needed) and runs the sample stress configuration,
# which drives the dependency-free SleepTester.
#
#   ./run-sample.sh                      # sample config
#   ./run-sample.sh -s my-config.xml     # any StressTestMain arguments
#   ./run-sample.sh --no-browser ...     # don't open the telemetry page
#
# With -s, the setup and test files in the config are listed before the run.
#
# Run from a terminal, it opens the telemetry web page in your browser once
# the run is up (not when the output goes to a file or a pipe, e.g. in CI).
# --no-browser, or STAMPEDE_NO_BROWSER=1, turns that off.
#
# While it runs:
#   telnet localhost 26666               # control port: status, stats, help, shutdown ...
#   http://localhost:26669/              # telemetry web page
set -e
STRESS_HOME="$(cd "$(dirname "$0")" && pwd)"
export STRESS_HOME
JAR="$STRESS_HOME/target/stampede-1.0-SNAPSHOT.jar"
if [ ! -f "$JAR" ]; then
  (cd "$STRESS_HOME" && mvn -q -B -DskipTests package)
fi
# --no-browser is this script's; everything else goes to StressTestMain
browser=true
[ -n "$STAMPEDE_NO_BROWSER" ] && browser=false
for arg in "$@"; do
  shift
  if [ "$arg" = "--no-browser" ]; then browser=false; else set -- "$@" "$arg"; fi
done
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

# open the telemetry page once it answers (in the background: java takes over this process)
if [ "$browser" = true ] && [ -t 1 ] && [ -n "$config" ] && [ -f "$config" ]; then
  # the config's watcher-port: a number, absent (the default, 26669), or off
  wp=$(sed -e '/<!--/d' "$config" | sed -n 's|.*<watcher-port>[[:space:]]*\([^<[:space:]]*\)[[:space:]]*</watcher-port>.*|\1|p' | head -1)
  case "$wp" in
    "") port=26669 ;;
    *[!0-9]*|0) port="" ;;   # -1: no telemetry page; 0: a port we cannot know here
    *) port=$wp ;;
  esac
  if [ "$(uname)" = Darwin ] && command -v open >/dev/null 2>&1; then opener=open
  elif command -v xdg-open >/dev/null 2>&1; then opener=xdg-open
  else opener=""
  fi
  if [ -n "$port" ] && [ -n "$opener" ]; then
    url="http://localhost:$port/"
    echo "opening $url in your browser when the run is up (--no-browser to skip)"
    (
      i=0
      while [ $i -lt 120 ]; do
        if curl -s -o /dev/null --max-time 1 "$url" 2>/dev/null; then
          "$opener" "$url" >/dev/null 2>&1
          exit 0
        fi
        i=$((i + 1))
        sleep 1
      done
    ) &
  fi
fi
exec java -DSTRESS_HOME="$STRESS_HOME" -jar "$JAR" "$@"
