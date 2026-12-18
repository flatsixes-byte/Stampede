# Sample configurations

Paths in these files use `${STRESS_HOME}`, which `run-sample.sh` sets to the
project directory.

## Stress configs (how many users, for how long, which tests)

| File | What it runs |
|---|---|
| `stress-config-reference.xml` | **Start here.** Uses every setting, each with a comment and its default, and points to most of the other samples: database setup, sleep, load, CRUD, query and scheduled tests. `./run-sample.sh -s config/samples/stress-config-reference.xml` |
| `stress-config.xml` | `SleepTester` load plus a scheduled test, no system needed. `./run-sample.sh` |
| `db/db-stress-config.xml` | Database setup, then loaders, a CRUD mix and queries side by side, against the in-memory adapter. `./run-sample.sh -s config/samples/db/db-stress-config.xml` |
| `mongodb/mongo-stress-config.xml` | MongoDB at the server in `mongodb/connectInfo.xml`. Setup: a fresh database and indexes, a generated load that writes generated queries, and a directory import. Then a CRUD mix, CRUD lifecycles, hand-written queries and generated queries side by side. `./run-mongo-local.sh` (see the [MongoDB guide](mongodb/README.md)) |
| `mongodb/mongo-breaking-point-config.xml` | A breaking-point search: the MongoDB mix (`mongodb/crud-mix-breaking-point.xml`) steps its rate up until p99 goes over 20 ms, and reports the highest rate held. `./run-mongo-local.sh --breaking-point` |
| `mongodb/atlas-search-config.xml` | Atlas Search: import the sample orders, build a search index, then run search queries alongside generated queries. `./run-sample.sh -s config/samples/mongodb/atlas-search-config.xml -c config/samples/mongodb/connectInfo-atlas.xml` |

## Test files: one or more per tester type

Run any single file with
`java -jar target/stampede-1.0-SNAPSHOT.jar -t <file>`.

| Tester type | Sample | Shows |
|---|---|---|
| `SleepTester` | `tests/sleep-test.xml`, `tests/sleep-test-slow.xml` | Simulated latency and failure rate; rate limiting |
| `HttpTester` | `tests/http-test.xml` | POSTing generated JSON, expected status, headers |
| `SampleSchedule` | `tests/schedule-test.xml` | Interval or cron scheduled job |
| `SetupTester` | `db/setup.xml` | One-off database commands before the load (drop, create) |
| `LoadTester` | `db/load-test.xml` | Bulk inserts in batches; records/sec |
| `CRUDTester` | `db/crud-lifecycle.xml` | Create, read, update, delete with verification of every step |
| `CRUDTester` | `db/crud-mix.xml` | Weighted read/update/insert/delete workload |
| `QueryTester` | `db/query-test.xml` | Weighted named queries with generated parameters |
| `MongoLoadTester` | `mongodb/load-test.xml` | Generated documents, MB/sec, query generation written to a file |
| `MongoLoadTester` | `mongodb/load-directory.xml` | Loading every file in `mongodb/data/` (JSON Lines, a JSON array, gzipped) |
| `MongoCRUDTester` | `mongodb/crud-lifecycle.xml` | findOneAndUpdate, causal consistency, a generated query step |
| `MongoCRUDTester` | `mongodb/crud-mix.xml` | $inc updates, majority writes, weighted generated queries |
| `MongoQueryTester` | `mongodb/query-test.xml` | Filters, sorted find, aggregation, count, distinct, explain, require-index |
| `MongoQueryTester` | `mongodb/query-generated.xml` | Runs the queries `load-test.xml` generated |
| `MongoQueryTester` | `mongodb/query-import.xml` | Generates its own queries by sampling the collection |
| `SetupTester` | `mongodb/setup.xml` | Fresh database and indexes |
| `SetupTester` | `mongodb/search-setup.xml` | Atlas Search index, waiting until it can be queried (Atlas only) |
| `MongoQueryTester` | `mongodb/query-search.xml` | `$search` text, fuzzy and compound queries, and `$searchMeta` facets (Atlas only) |

The `db/` samples use `<adapter>memory</adapter>`, the built-in in-memory
database, and need nothing installed. `db/load-test.xml` and
`db/crud-lifecycle.xml` also show `<query-generation>`. The `mongodb/`
samples use the MongoDB testers. All of them take their server from
`mongodb/connectInfo.xml`, so that's the one file to edit. To run one on
its own, use
`java -jar target/stampede-1.0-SNAPSHOT.jar -t config/samples/mongodb/query-test.xml -c config/samples/mongodb/connectInfo.xml`.

## Supporting files

| File | Purpose |
|---|---|
| `connectInfo.xml` | Servers, credentials and user pools |
| `mongodb/connectInfo.xml` | A local MongoDB, for the MongoDB samples |
| `mongodb/connectInfo-atlas.xml` | MongoDB Atlas: add `-c config/samples/mongodb/connectInfo-atlas.xml` to run any MongoDB sample against Atlas. Credentials come from environment variables. Includes the Atlas checklist. |
| `mongodb/data/` | 800 sample orders in three files, for directory loading |
| `templates/fields.xml`, `db/fields.xml` | Data generator fields (names, emails, numbers, dates, ...) |
| `templates/order.json`, `templates/customer.xml` | Text and XML templates for generated documents |
| `scripts/raise-load.txt` | Control-port script (`CommandClient -in`) |
