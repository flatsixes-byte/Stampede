# Sample configurations

Paths in these files use `${STRESS_HOME}`, which `run-sample.sh` sets to the
project directory.

## Stress configs (how many users, for how long, which tests)

| File | What it runs |
|---|---|
| `stress-config-reference.xml` | **Start here.** Uses every setting, each with a comment and its default, and points to most of the other samples: database setup, sleep, load, CRUD, query and scheduled tests. `./run-sample.sh -s config/samples/stress-config-reference.xml` |
| `stress-config.xml` | `SleepTester` load plus a scheduled test, no system needed. `./run-sample.sh` |
| `db/db-stress-config.xml` | Database setup, then loaders, a CRUD mix and queries side by side, against the in-memory adapter. `./run-sample.sh -s config/samples/db/db-stress-config.xml` |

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

The database samples use `<adapter>memory</adapter>`, the built-in in-memory
database. To test a real database, change `<adapter>` and `<connection>` (or
put the server in `connectInfo.xml`). The query text in `query-test.xml` is
written in the in-memory adapter's query language, so it needs rewriting in
the target database's own query language.

## Supporting files

| File | Purpose |
|---|---|
| `connectInfo.xml` | Servers, credentials and user pools |
| `templates/fields.xml`, `db/fields.xml` | Data generator fields (names, emails, numbers, dates, ...) |
| `templates/order.json`, `templates/customer.xml` | Text and XML templates for generated documents |
| `scripts/raise-load.txt` | Control-port script (`CommandClient -in`) |
