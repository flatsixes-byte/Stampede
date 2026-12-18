#!/bin/sh
# Runs the MongoDB samples against MongoDB Atlas.
#
#   ./run-mongo-atlas.sh            # setup, load, CRUD and query tests
#   ./run-mongo-atlas.sh --search   # Atlas Search sample: search index and $search queries
#   ./run-mongo-atlas.sh --soak     # 15-minute run; watch http://localhost:26669/Stats
#   ./run-mongo-atlas.sh --tests    # unit tests, including the ones that need a server
#   ./run-mongo-atlas.sh --build    # rebuild the jar first (after changing the code)
#   ./run-mongo-atlas.sh --no-browser  # don't open the telemetry page (it opens by default from a terminal)
# Anything else is passed on to StressTestMain, e.g. -l 3 to loop three times.
#
# Set first (credentials stay out of files):
#   export ATLAS_URI='mongodb+srv://cluster0.xxxxx.mongodb.net'   # no user:password in it
#   export ATLAS_USER=...  ATLAS_PASSWORD='...'                    # an Atlas database user
# This machine's IP address must be on the project's Network Access list.
set -e
STRESS_HOME="$(cd "$(dirname "$0")" && pwd)"
SAMPLES=config/samples/mongodb

search=false tests=false build=false soak=false
while [ $# -gt 0 ]; do
  case "$1" in
    --search) search=true ;;
    --soak) soak=true ;;
    --tests) tests=true ;;
    --build) build=true ;;
    --no-browser) export STAMPEDE_NO_BROWSER=1 ;;   # don't open the telemetry page
    -h|--help) sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) break ;;
  esac
  shift
done

for v in ATLAS_URI ATLAS_USER ATLAS_PASSWORD; do
  eval "[ -n \"\${$v}\" ]" || { echo "$v is not set (see ./run-mongo-atlas.sh --help)" >&2; exit 1; }
done
case "$ATLAS_URI" in
  *@*) echo "put the user and password in ATLAS_USER and ATLAS_PASSWORD, not in ATLAS_URI" >&2; exit 1 ;;
esac
echo "target: Atlas ($ATLAS_URI as $ATLAS_USER)"

cd "$STRESS_HOME"
if $tests; then
  # the unit tests take one URI, so add the URL-encoded user and password to it
  STAMPEDE_MONGODB_URI="$(python3 -c 'import os, urllib.parse as u
q = lambda v: u.quote(os.environ[v], safe="")
scheme, rest = os.environ["ATLAS_URI"].split("://", 1)
print(scheme + "://" + q("ATLAS_USER") + ":" + q("ATLAS_PASSWORD") + "@" + rest)')"
  export STAMPEDE_MONGODB_URI
  exec mvn -B -ntp verify "$@"
fi
if $build; then
  mvn -q -B -ntp -DskipTests package
fi
config=$SAMPLES/mongo-stress-config.xml
if $search; then
  config=$SAMPLES/atlas-search-config.xml
elif $soak; then
  config=$SAMPLES/mongo-soak-config.xml
fi
exec ./run-sample.sh -s "$config" -c $SAMPLES/connectInfo-atlas.xml "$@"
