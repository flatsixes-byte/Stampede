#!/bin/sh
# Runs the MongoDB samples against a local MongoDB server.
#
#   ./run-mongo-local.sh            # setup, load, CRUD and query tests
#   ./run-mongo-local.sh --soak     # 15-minute run; watch http://localhost:26669/Stats
#   ./run-mongo-local.sh --stall-demo  # 3-minute run in which one user hangs on purpose,
#                                   # to show a stalled thread abandoned and recovering
#   ./run-mongo-local.sh --profile-demo  # 3-minute run with a load profile: ramp, hold, spike
#   ./run-mongo-local.sh --breaking-point  # steps the rate up until the SLOs fail: the highest rate held
#   ./run-mongo-local.sh --tests    # unit tests, including the ones that need a server
#   ./run-mongo-local.sh --build    # rebuild the jar first (after changing the code)
#   ./run-mongo-local.sh --no-browser  # don't open the telemetry page (it opens by default from a terminal)
# Anything else is passed on to StressTestMain, e.g. -l 3 to loop three times.
#
# The server is set in config/samples/mongodb/connectInfo.xml
# (mongodb://localhost:27017); MONGODB_URI overrides it for --tests.
# If the server is down and Homebrew installed it, it is started.
set -e
STRESS_HOME="$(cd "$(dirname "$0")" && pwd)"
URI="${MONGODB_URI:-mongodb://localhost:27017}"

tests=false build=false soak=false stall_demo=false profile_demo=false breaking_point=false
while [ $# -gt 0 ]; do
  case "$1" in
    --soak) soak=true ;;
    --tests) tests=true ;;
    --build) build=true ;;
    --stall-demo) stall_demo=true ;;
    --profile-demo) profile_demo=true ;;
    --breaking-point) breaking_point=true ;;
    --no-browser) export STAMPEDE_NO_BROWSER=1 ;;   # don't open the telemetry page
    -h|--help) sed -n '2,17p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) break ;;
  esac
  shift
done

ping() { mongosh "$URI" --quiet --eval 'db.runCommand({ping: 1}).ok' >/dev/null 2>&1; }

echo "target: local MongoDB ($URI)"
if command -v mongosh >/dev/null 2>&1 && ! ping; then
  if command -v brew >/dev/null 2>&1 && brew list mongodb-community >/dev/null 2>&1; then
    echo "MongoDB is not running; starting it with Homebrew"
    brew services start mongodb/brew/mongodb-community >/dev/null
    i=0
    until ping; do
      i=$((i + 1))
      [ $i -lt 30 ] || { echo "MongoDB did not start (see: brew services info mongodb-community)" >&2; exit 1; }
      sleep 1
    done
  else
    echo "no MongoDB answering at $URI; start mongod first" >&2
    exit 1
  fi
fi

cd "$STRESS_HOME"
if $tests; then
  STAMPEDE_MONGODB_URI="$URI" exec mvn -B -ntp verify "$@"
fi
if $build; then
  mvn -q -B -ntp -DskipTests package
fi
config=config/samples/mongodb/mongo-stress-config.xml
if $soak; then
  config=config/samples/mongodb/mongo-soak-config.xml
fi
if $profile_demo; then
  config=config/samples/mongodb/mongo-profile-config.xml
fi
if $breaking_point; then
  config=config/samples/mongodb/mongo-breaking-point-config.xml
fi
if ! $stall_demo; then
  exec ./run-sample.sh -s "$config" "$@"
fi

# Stall demo: normal MongoDB tests plus one user that hangs on purpose.
cat <<'BANNER'

=====================================================================
 STALL DEMO - the stall and the abandoned thread below are INTENTIONAL
 One simulated user hangs for 60 s on purpose while the MongoDB tests
 keep running. Expect STALLED (5 s), ABANDONED (20 s) and RECOVERED
 (60 s). The stall-demo failure this run reports is the point.
 Watch: http://localhost:26669/Stats and /TelemetryList
=====================================================================

BANNER
exec ./run-sample.sh -s config/samples/mongodb/mongo-stall-demo-config.xml "$@"
