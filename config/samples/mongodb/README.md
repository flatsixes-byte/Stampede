# Running the MongoDB samples on a local server

This guide runs Stampede's MongoDB samples against a MongoDB server on your own machine. For MongoDB Atlas, see [Local MongoDB or Atlas](../../../README.md#local-mongodb-or-atlas) in the main README. Atlas runs the same samples with `./run-mongo-atlas.sh`.

## 1. Prerequisites

* Java 11 or newer, and Maven.
* MongoDB Community Server 7.0 or newer, with `mongosh`. On a Mac with Homebrew:

  ```bash
  brew tap mongodb/brew
  brew install mongodb-community mongosh
  ```

  If Homebrew refuses to load the formula from an "untrusted tap", trust MongoDB's official tap for these two formulas, then run the install again:

  ```bash
  brew trust --formula mongodb/brew/mongodb-community
  brew trust --formula mongodb/brew/mongodb-database-tools
  ```

  For Linux and Windows, see MongoDB's [installation guide](https://www.mongodb.com/docs/manual/installation/), or use Docker:
  `docker run -d --name mongo -p 27017:27017 mongo:8.0`

## 2. Start MongoDB

```bash
brew services start mongodb/brew/mongodb-community   # also restarts at login
mongosh --eval 'db.runCommand({ping: 1})'            # { ok: 1 } means it is up
```

You can skip this step on a Mac, because `run-mongo-local.sh` starts a Homebrew-installed server if it is down.

## 3. Run the samples

From the project root:

```bash
./run-mongo-local.sh
```

The script:
1. checks that MongoDB answers at `mongodb://localhost:27017`;
2. builds the jar if there isn't one;
3. lists the setup and test files it will run;
4. runs `mongo-stress-config.xml`.

On a recent laptop it takes about 10 seconds. The setup loads 10,800 documents and the tests run about 22,000 operations.

| Option | What it does |
|---|---|
| `--soak` | A 15-minute run (`mongo-soak-config.xml`); watch `http://localhost:26669/Stats`. |
| `--stall-demo` | A 3-minute run in which one user hangs on purpose, to show the stall watchdog (`mongo-stall-demo-config.xml`). |
| `--profile-demo` | A 3-minute run with a load profile: 200 operations a second, a ramp to 2000, a spike to 6000 and recovery (`mongo-profile-config.xml`). Open the report it prints at the end. |
| `--breaking-point` | A breaking-point search: the MongoDB mix from 1000 operations a second, 50% more every 15 s, until a step misses the SLOs (p99 over 20 ms or errors over 0.1%) or cannot be kept up (`mongo-breaking-point-config.xml`). It prints the highest rate held; the report's Breaking point section lists every step. |
| `--no-browser` | Doesn't open the telemetry page in your browser. By default, a run started from a terminal opens `http://localhost:26669/` once it is up. `STAMPEDE_NO_BROWSER=1` turns that off for good. |
| `--build` | Rebuilds the jar first. Use it after changing the Java code, because otherwise the existing jar is used. |
| `--tests` | Runs the unit tests (`mvn verify`) instead, including the MongoDB tests that need a server. The tests use their own databases, `stampede_contract` and `stampede_testers`. |
| `--help` | Shows the options. |
| anything else | Passed on to the framework, for example `-l 3`. |

`./run-mongo-local.sh` is shorthand for:

```bash
./run-sample.sh -s config/samples/mongodb/mongo-stress-config.xml
```

## 4. What runs

`mongo-stress-config.xml` lists the files to run. The script prints this list before it starts.

**Setup** (in order, once):

| File | Tester | What it does |
|---|---|---|
| `setup.xml` | `SetupTester` | Pings the server and logs the round-trip time. Drops and recreates the `stampede_shop` database. Creates the indexes. |
| `load-test.xml` | `MongoLoadTester` | Loads 10,000 generated orders into `orders`. Generates simple and complex queries that find that data and writes them to `target/mongo-generated-queries.xml`. |
| `load-directory.xml` | `MongoLoadTester` | Imports the 800 orders in `data/` (`.jsonl`, `.json` and `.jsonl.gz`) into `orders_import`. Writes queries for them to `target/mongo-import-queries.xml`. |

**Stress tests** (several users at once: 3 to 8 at a time, 16 in all, for at most 10 minutes):

| File | Tester | Operation name |
|---|---|---|
| `crud-mix.xml` | `MongoCRUDTester` | `mongo-mix`: a weighted mix of reads, inserts, updates (`$inc`), deletes and generated queries |
| `crud-lifecycle.xml` | `MongoCRUDTester` | `mongo-crud`: create → read → update → read → generated query → delete → verify deleted |
| `query-test.xml` | `MongoQueryTester` | `mongo-query`: hand-written finds, aggregations, count and distinct |
| `query-generated.xml` | `MongoQueryTester` | `mongo-genq`: the queries that `load-test.xml` generated |
| `query-import.xml` | `MongoQueryTester` | `mongo-importq`: queries generated from a sample of `orders_import` |

To change what runs, edit `mongo-stress-config.xml`. To point at a different server or database, edit `connectInfo.xml`.

## 5. Reading the results

When the run ends, the framework prints a `STATS` line for every operation and step, in milliseconds:

```
STATS mongo-mix count=12000 failures=0 min=0 mean=0.2 p50=0 p90=0 p95=2 p99=4 max=12 tput=1869.45/s
STATS mongo-crud.query-or count=89 failures=0 min=2 mean=4.4 p50=4 p90=6 p95=7 p99=9 max=9 tput=13.88/s
```

* **p50 / p90 / p99:** half, 90%, and 99% of operations were at least this fast. `p99` is the slow tail that users notice.
* **tput:** operations per second.
* **failures:** should be 0. Failures are written with details to the results log.
* Steps appear as `operation.step`: `mongo-crud.create`, `mongo-crud.query-range`, and so on. Each generated query kind has its own line, for example `query-and` or `query-in`.

Files written by a run:

| File | Contents |
|---|---|
| `results/<date>_<config>/` (in the project folder, not `target/`) | This run's results: every operation in `operations.csv.gz`, `summary.csv`/`.json`, `telemetry.jsonl`, `events.csv`, `results.log` and `console.log`. See [Run results](../../../README.md#run-results-for-analysis). |
| `target/mongo-generated-queries.xml`, `target/mongo-import-queries.xml` | The generated queries. You can reuse them in your own query tests with `<queries file="...">`. |

To look at the data afterwards:

```bash
mongosh stampede_shop --eval 'db.orders.countDocuments(); db.orders.findOne()'
```

## 6. While it runs

```bash
telnet localhost 26666     # control port: status, stats, help, shutdown
open http://localhost:26669/   # live telemetry page
```

`http://localhost:26669/metrics` has the same figures for Prometheus, including the server's own statistics (`stampede_db_server_*`).

Every run also samples the MongoDB server itself (`serverStatus`) every 5 seconds: connections, queued operations, cache, and reads, writes and network traffic per second. They go into the run's `server-metrics.jsonl` and the report's **Database server** charts, so you can see whether the server or the load generator ran out first. On Atlas's free M0 tier the database user may not run `serverStatus`, so the run prints one note and carries on without them.

## 7. Running a single test

`-t` runs individual test files, once each. Files given together run at the same time, so run the setup files one at a time. The query and CRUD tests need the setup files to have run first, because those create the data:

```bash
cd config/samples/mongodb
../../../run-sample.sh -c connectInfo.xml -t setup.xml
../../../run-sample.sh -c connectInfo.xml -t load-test.xml
../../../run-sample.sh -c connectInfo.xml -t query-test.xml
```

Each `-t` run gets a results folder too, `results/<date>_tests-<file>/`.


## 8. Stopping MongoDB

```bash
brew services stop mongodb-community
```

## Troubleshooting

| Symptom | Fix |
|---|---|
| `no MongoDB answering at mongodb://localhost:27017` | Start the server (step 2). Check with `brew services list`. |
| `cannot connect to ... check that mongod is running` | The same: the server is down, or it listens on another port. Set the `uri` in `connectInfo.xml`. |
| Code changes have no effect | Run with `--build`. |
| `Address already in use` on port 26666, 26667 or 26669 | A previous run is still going. Stop it with `shutdown` on the control port, or change the ports in the stress config. |
| Authentication errors | Your server requires a login. Uncomment `<username>` and `<password>${MONGODB_PASSWORD}</password>` in `connectInfo.xml`, and `export MONGODB_PASSWORD=...`. |
| `transactions` needs a replica set | The community server runs standalone by default. Leave the `transactions` parameter off, or start `mongod` as a single-node replica set. |
