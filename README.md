# Stampede

[![build](https://github.com/flatsixes-byte/Stampede/actions/workflows/build.yml/badge.svg)](https://github.com/flatsixes-byte/Stampede/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)

*Many users. One system. Find the breaking point.*

Stampede is a general-purpose, multi-threaded stress and performance test
framework for Java 11+. You write a small **tester** class that knows how to talk to your
system. The framework handles everything else: thread management, ramp-up
and pacing, results logging, response-time statistics, live telemetry, a
control port for changing load mid-run, scheduled checks, background
validation, and test data generation.

## Quick start

```sh
mvn package                    # builds target/stampede-1.0-SNAPSHOT.jar (+ target/lib)
./run-sample.sh                # runs config/samples/stress-config.xml using the built-in SleepTester
```

The run scripts open the telemetry web page (`http://localhost:26669/`) in
your browser once the run is up, when started from a terminal (not when the
output goes to a file or a pipe, as in CI). Add `--no-browser` to skip it,
or set `STAMPEDE_NO_BROWSER=1` in your shell profile to turn it off for good.

While it runs:

```sh
telnet localhost 26666         # control port: help, status, stats, maxusers 8, shutdown ...
open http://localhost:26669/   # telemetry web page (also /telemetry.json and /metrics), if it did not open itself
```

To run one or more test files directly, without a stress config:

```sh
java -jar target/stampede-1.0-SNAPSHOT.jar -t config/samples/tests/sleep-test.xml -l 2
java -jar target/stampede-1.0-SNAPSHOT.jar -list           # list registered test types
```

| Option | Meaning |
|---|---|
| `-s file` | run a stress config (long-running, multi-user) |
| `-t files...` | run test files once each, concurrently |
| `-c file` | connection info file (overrides the stress config's) |
| `-props file` | properties XML overriding `StressTestDefaults.xml` |
| `-l n` | loops per test file, with `-t` |
| `-list` | list the registered test types |
| `-compare [runA] runB` | compare two run folders, or `runB` with the previous run of the same config. See [Comparing runs](#comparing-runs) |
| `-report runFolder...` | rebuild a run folder's `report.html`. See [The run report](#the-run-report) |

## Concepts

There are three kinds of configuration file:

| File | Answers | Example |
|---|---|---|
| **stress config** | *How*: how many users, for how long, which tests, which ports | `config/samples/stress-config.xml` |
| **connection info** | *Where*: hosts, ports, credentials, replicas, users | `config/samples/connectInfo.xml` |
| **test file** | *What*: one test's type, iterations, pacing and parameters | `config/samples/tests/*.xml` |

At run time:

```
StressTestMain
 └─ StressManager ── polls, keeps min..max users running, enforces total-users / max-minutes
     ├─ ThreadManager ── one TestRunner thread per user slot
     │    └─ TestRunner ── creates a StressTester from the TesterRegistry; runs it each loop
     ├─ StressScheduler (Quartz) ── scheduled tests (cron or interval)
     ├─ ValidationManager ── thread pool for background / eventual-consistency checks
     ├─ TelemetryServer (TCP)  +  TelemetryWatcher (HTTP)
     ├─ CommandProcessor (TCP, localhost-only by default)
     └─ ResultsLoggers + ResponseTimeStats
```

## Writing a tester

Most testers extend `IterativeStressTester` and implement one iteration. The
base class handles loops, iterations, duration, rate limiting, timing, the
results log, statistics and telemetry.

```java
package com.acme.stress;

public class OrderTester extends IterativeStressTester {
  private OrderClient client;

  @Override public String getTestType() { return "OrderTester"; }

  @Override public void connect() {
    ConnectionInfo info = getConnectionData().getPrimaryServer().getInfo();
    client = new OrderClient(info.getHost(), info.getPort(), info.getUsername(), info.getPassword());
  }

  @Override protected boolean runIteration(long i) throws Exception {
    return client.placeOrder(testData.getParameter("sku", "ABC-1")).isOk();
  }

  @Override public void disconnect() { client.close(); }
}
```

Return `true` for a pass and `false` for a fail. A thrown exception also
counts as a failure. Testers that need full control can extend
`StressTester` and implement `runTest()` instead.

Register a tester in any one of these ways:

1. list it in `META-INF/services/org.stressframework.core.StressTester` in your jar (ServiceLoader);
2. add `stress.extension.N` entries to a properties file passed with `-props`;
3. use the fully qualified class name in the test file's `<testtype>`.

Put your jar on the classpath, for example
`java -cp "target/stampede-1.0-SNAPSHOT.jar:target/lib/*:my-testers.jar" org.stressframework.core.StressTestMain -s ...`.

### Included example testers

| Type | Purpose |
|---|---|
| `SleepTester` | Simulated latency and failure rate, and on request a deliberate stall (`stall-after`, `stall-seconds`). No dependencies; use it for trials and as a template. |
| `HttpTester` | Any HTTP endpoint (`java.net.http`). Supports a URL and body generated from templates, expected status and body, headers and basic auth. |
| `LoadTester`, `CRUDTester`, `QueryTester`, `SetupTester` | Generic database testers. See [Database testing](#database-testing). |
| `MongoLoadTester`, `MongoCRUDTester`, `MongoQueryTester` | MongoDB testers: directory loading, write styles, transactions, query options and explain plans. See [MongoDB](#mongodb). |
| `SampleSchedule` | Scheduled job template (`ScheduleStressTester` + `PersistentStressJob`). |

## Test file reference

```xml
<stresstest>
  <testtype perf="true">HttpTester</testtype>   <!-- registered type or class name -->
  <numloops>1</numloops>                        <!-- repeats of the whole test -->
  <iterations>1000</iterations>                 <!-- operations per loop -->
  <duration>300</duration>                      <!-- optional cap, seconds -->
  <rate>20</rate>                               <!-- optional ops/sec per thread -->
  <sleeptime>0</sleeptime>                      <!-- optional random sleep 0..n ms between ops -->
  <maxtime>60</maxtime>                         <!-- optional: seconds before an op counts as stalled -->
  <max-backlog>50</max-backlog>                 <!-- optional, with rate or load: cap on late ops sent to catch up -->
  <load arrivals="poisson">                     <!-- optional: total rate for all users, in stages; see Load profiles -->
    <stage duration="5m" rate="100"/>
    <stage duration="5m" to-rate="500"/>
  </load>
  <operation-name>create-order</operation-name> <!-- statistics key -->
  <logoption>failures</logoption>               <!-- all | failures | none -->
  <logfilename>auto</logfilename>               <!-- auto = the stress config's results log -->
  <toscreen>true</toscreen>
  <request_time_limit><min>5000</min><max>10000</max></request_time_limit>
  <parameters>
    <param name="url">http://localhost:8080/api</param>
  </parameters>
</stresstest>
```

Testers read their own settings with `testData.getParameter(name)`,
`getIntParameter`, `getLongParameter` and `getBooleanParameter`. These look
in `<parameters>` first and then for a top-level element of that name. A
tester can also reach the raw XML through `testData.getRootElement()`.

Scheduled tests add a trigger:

```xml
<trigger><interval>15</interval><repeat>-1</repeat><start-delay>5</start-delay></trigger>
<!-- or -->
<trigger><crontab>0 0/5 * * * ?</crontab></trigger>
```

## Stress config reference

| Element | Default | Meaning |
|---|---|---|
| `connect-location` | | connection info file |
| `min-users` / `max-users` | 0 / 1 | refill to max when running drops to min |
| `total-users` | unlimited | stop after starting this many users in total |
| `max-minutes` | unlimited | stop after this long |
| `setup-locations/setup-location` | | tests run once, in order, before the load starts |
| `stress-tests/test-location` | | load tests, assigned round-robin to users |
| `schedule-tests/test-location` | | Quartz-scheduled tests |
| `results-dir` | `$STRESS_HOME/results` | where each run's folder is made. See [Run results](#run-results-for-analysis) |
| `operations-log` | true | write every operation to the run's `operations.csv.gz` |
| `slos` | none | pass/fail limits checked at the end of the run. See [SLOs](#passfail-limits-slos) |
| `results-logfile` | `results.log` in the run folder | a fixed results log instead (`auto` in a test file refers to this); an existing file is renamed with its date first, never appended to |
| `telemetry-port` | 26667 | `-1` disables, `0` picks any free port |
| `cmd-port` | 26666 | control port |
| `cmd-bind-address` | 127.0.0.1 | address the control port listens on |
| `watcher-port` | 26669 | HTTP telemetry page |
| `poll-interval` | 15 | seconds between manager polls |
| `stats-interval` | 60 | seconds between STATS lines and telemetry |
| `warm-up` | 0 | seconds at the start of the load left out of the statistics, SLOs and summary. See [Warm-up](#warm-up) |
| `server-metrics` | 5 | seconds between samples of the database server's own statistics; `0` turns them off. See [Database server metrics](#database-server-metrics) |
| `output-interval` | | seconds between thread-state dumps |
| `validation-threads` | 1 | size of the validation pool |
| `max-time` | 60 | seconds before an operation counts as stalled; `0` turns it off; a test's `<maxtime>` overrides it. See [Stalls](#stalls-and-coordinated-omission) |
| `abandon-after` | 30 | seconds a stalled thread gets to return before it is abandoned and replaced |
| `max-abandoned` | unlimited | most abandoned threads allowed to be stuck at once |

Paths may use `${NAME}`, which is taken from a system property or an
environment variable. The legacy bare tokens `STRESS_HOME`, `QA_HOME`,
`QA_TESTDATA` and `TMP_DIR` also work.

## Control port commands

Connect with `telnet localhost 26666`, or script the commands with
`org.stressframework.command.CommandClient -port 26666 -in script.txt`.

`help`, `status`, `uptime`, `stats`, `minusers n`, `maxusers n`,
`test start <file>`, `test add <file>`, `thread stop <n|all>`,
`output-interval n`, `testtypes`, `logging <logger> <level>`,
`get_property`, `set_property`, `get_properties`, `telemetry`, `ports`,
`shutdown`, `quit`.

> **Security:** the control port is unauthenticated. It can start tests,
> change load and stop the run. It binds to localhost by default. Only set
> `cmd-bind-address` to another address on a trusted network.

The same commands are on the telemetry page at
`http://localhost:26669/Control` (the **control** link on every page, and
at the top of Active test threads): forms for the users, starting and
adding tests, stopping threads, logging, output and shutdown, and the
current `status`. They run through the control port's own command
processor, so they behave exactly as from telnet.

The page answers only the clients the control port would: this machine,
unless `cmd-bind-address` opens the port to others. Its forms carry a
secret token, so another web site open in your browser cannot send commands
to it.

The logging level form (and the `logging <logger> <level>` command) changes
the MongoDB driver's and Quartz's logging while the run is going: for
example `org.mongodb.driver.protocol.command` at `FINE` prints every command
sent to MongoDB and how long it took, to the console and the run's
`console.log`. They log at `WARNING` by default. On a busy run `FINE` is
thousands of lines a second, so turn it up briefly and back to `WARNING`. A
`-Djava.util.logging.config.file=...` replaces this set-up with your own.

Every command that changes the run, from the page or the port, is logged as
a `CONTROL` event in `events.csv` with where it came from (`maxusers 12 |
from control page 127.0.0.1`), and marked on the report's charts, so you
can see what each change did to throughput and response times.

## Results and statistics

### Run results for analysis

Every run gets its own folder, named after its start time and its stress
config (or first test file with `-t`), so runs are never mixed:

```
results/2026-12-17_12-23-05_mongo-soak-config/
  operations.csv.gz   every operation: pass or fail, service and response time
  events.csv          events: STALLED, ABANDONED, RECOVERED, STAGE, STEP, BEHIND, WARM-UP END, CONTROL
  telemetry.jsonl     a snapshot of the telemetry data every stats interval
  server-metrics.jsonl  the database server's own statistics, every few seconds
  summary.csv         final statistics, one row per operation
  summary.json        the same, plus the run's settings and stall counts
  results.log         the human-readable results log
  console.log         everything printed to the console
  report.html         a page with charts of the run, to open or publish
```

The folder is printed at the start and end of the run, and `results/` is
not touched by `mvn clean` (it is ignored by git).

* **`operations.csv.gz`** has one row per operation, whatever the test's
  `logoption`: `time,thread,test,operation,result,service_ms,response_ms,info`.
  `time` is when it started; `result` is `PASS`, `FAIL` or `SKIPPED`;
  times are in milliseconds to the microsecond; `response_ms` is set for
  rate-paced operations; `info` holds the error for failures. CRUD steps
  (`mongo-crud.read`) and connects (`mongo-crud.connect`) have their own
  rows. It is written by a background thread, compressed (a 15-minute
  soak of about 3.6 million operations is around 40 MB) and flushed every
  second, so a run that is killed still leaves its data.
* **`telemetry.jsonl`** has one JSON object per line,
  `{"time": "...", "data": {"stats.mongo-mix.p99_ms": "4.83", ...}}`: the
  same data as `/telemetry.json`, taken every `stats-interval`, so response
  times, throughput and stall counts can be charted over the run.
* **`server-metrics.jsonl`** has one sample of the database server's own
  statistics per line, `{"time": "...", "server": "localhost:27017",
  "gauges": {"connections.current": 99, ...}, "counters":
  {"operations.reads": 27340290, ...}}`. See
  [Database server metrics](#database-server-metrics).
* **`summary.csv` / `summary.json`** are rewritten every stats interval and
  at the end, so even a run that dies has a summary.

For example, with [DuckDB](https://duckdb.org):

```sql
-- percentiles per operation, from every operation of the run
SELECT operation, count(*) AS ops, count(*) FILTER (result = 'FAIL') AS failures,
       quantile_cont(service_ms, 0.5) AS p50, quantile_cont(service_ms, 0.99) AS p99
FROM 'results/2026-12-17_12-23-05_mongo-soak-config/operations.csv.gz'
GROUP BY operation ORDER BY operation;

-- p99 per minute, to see whether it drifts over a soak
SELECT date_trunc('minute', time::TIMESTAMP) AS minute, quantile_cont(service_ms, 0.99) AS p99
FROM 'results/2026-12-17_12-23-05_mongo-soak-config/operations.csv.gz'
WHERE operation = 'mongo-mix' GROUP BY minute ORDER BY minute;
```

or with pandas: `pd.read_csv("results/.../operations.csv.gz", parse_dates=["time"])`.

### Pass/fail limits (SLOs)

A stress config can set limits that the run must meet:

```xml
<slos>
  <slo operation="mongo-mix" p99-ms="10" error-rate="0.1%"/>
  <slo operation="mongo-crud.*" p99.9-ms="50"/>
  <slo operation="mongo-load" min-throughput="5"/>
</slos>
```

They are checked against the final statistics when the run ends. Each
result is printed, logged and saved in `summary.json` and `report.html`,
and if any limit is missed the run exits with code **3** (instead of 0), so
a CI job or a nightly soak fails on its own:

```
SLO FAILED: 3 of 4 limits met
  PASS mongo-mix p99-ms 4.21 ms (limit 10 ms)
  PASS mongo-mix error-rate 0% (limit 0.1%)
  FAIL mongo-crud.query-in p99.9-ms 61.3 ms (limit 50 ms)
  ...
```

| Limit | Meaning |
|---|---|
| `p50-ms`, `p90-ms`, `p95-ms`, `p99-ms`, `p99.9-ms`, `max-ms`, `mean-ms` | at most this many milliseconds. Response times for rate-paced operations, service times otherwise (as in the statistics) |
| `error-rate` | failures / operations at most: `0.1%` or `0.001` |
| `max-failures` | at most this many failures |
| `min-throughput` | at least this many operations per second |

`operation` is an operation name or a pattern where `*` matches anything:
`mongo-crud.*` checks every CRUD step. An SLO whose operation never ran
fails, so a misspelt name cannot pass unnoticed.

### Comparing runs

```bash
java -jar target/stampede-1.0-SNAPSHOT.jar -compare results/<baseline run> results/<new run>
java -jar target/stampede-1.0-SNAPSHOT.jar -compare results/<new run>    # with the previous run of the same config
```

prints p50, p99, p99.9, error rate and throughput of each operation side by
side and flags regressions:

```
operation           p50 ms  A > B          p99 ms  A > B       ...  per sec  A > B
mongo-crud.query-in   5.23 > 5.31 +2%   12.0 > 16.9 +41%       ...   2.68 > 2.66 -1%   REGRESSION: p99
mongo-mix            0.065 > 0.066 +2%   4.32 > 4.40 +2%       ...    261 > 262 +0%
```

A regression is p50, p99 or p99.9 up by more than 10% **and** by at least
0.5 ms (so changes in sub-millisecond times are not flagged as noise),
throughput down by more than 10%, or the error rate up by more than 0.1
percentage points. `-threshold 5` and `-min-ms 0.1` change those. The exit
code is 3 when anything regressed, 0 otherwise.

A figure is only judged when both runs have enough operations for it to
mean something: 100 for p50, 1,000 for p99 and throughput, 10,000 for
p99.9. With 100 operations "p99.9" is simply the slowest one, so two short
runs would differ by chance; compare runs of a few minutes or more.
Operations found in only one run (such as randomly generated queries) are
listed on one line each and not compared.

### The run report

At the end of every run Stampede writes `report.html` into the run folder:
one self-contained page (no external scripts, styles or fonts), so it can
be opened locally, attached or published anywhere. It shows:

* the run's details, duration, operations, failures and stall counts,
* the SLO results, if the config has any,
* for a chosen operation, charts over time of operations per second,
  p50/p99/max, and failures, with stall events and load profile stages
  marked and the warm-up shaded. Percentiles are
  worked out for each time window from `operations.csv.gz` (not the
  cumulative figures), so a slowdown in the middle of a soak shows where it
  happened. The latency chart switches to a log scale when a stall dwarfs
  everything else, and has a table view of every value,
* for a [breaking-point search](#finding-the-breaking-point), every step
  with its rate, the rate done, p50, p99 and why it failed,
* the [database server's own statistics](#database-server-metrics) over
  the run, on the same time axis,
* the statistics for the whole run and the stall events.

The end of the run prints its address, ready to paste into a browser:
`report (open in a browser): file:///.../results/<run>/report.html`.
`java -jar target/stampede-1.0-SNAPSHOT.jar -report results/<run>` rebuilds
it, for example for a run that was killed.

### Run reports on the telemetry page

While a stress run is going, `http://localhost:26669/Reports` (the
**run reports** link on every telemetry page) lists this run and the
earlier runs in the results folder, newest first: start, config, duration,
operations, failures, SLO result and stalls, with links to each run's report
and files.

* **report so far** builds the current run's report from what it has
  logged up to now; the full report is still written when the run ends.
* Pick a baseline **A** and a run **B** and press **Compare** for the
  `-compare` table in the browser, with regressions highlighted.
* **files** lists a run's files to open or download (`operations.csv.gz`,
  `summary.json`, the logs and so on).

Only the known files of run folders are served, nothing else on the
machine. To browse the reports when no run is going, start a watcher on
its own (it connects to a run's telemetry whenever one starts):

```bash
java -cp target/stampede-1.0-SNAPSHOT.jar org.stressframework.telemetry.TelemetryWatcher localhost 26667 26669 results
open http://localhost:26669/Reports
```

### Database server metrics

A slow run is either the load generator or the server. To tell which,
Stampede samples the database server's own statistics through the run,
every 5 seconds (`<server-metrics>` in the stress config; `0` turns it
off), on a connection of its own. They go into `server-metrics.jsonl`, the
report's **Database server** section (charts on the same time axis as the
operations, with stages and steps marked) and `/metrics`.

From MongoDB (`serverStatus`): connections (current and active), queued
readers and writers, WiredTiger cache in use and dirty, resident memory,
and per second: reads, writes and commands, documents returned and
written, and network traffic. Gauges are levels at the time; counters are
turned into rates between two samples.

Reading them needs the `serverStatus` action (MongoDB's `clusterMonitor`
role). Where the user may not (Atlas's free M0 tier), the run prints one
note, `server metrics for ...: cannot read the server's statistics:
serverStatus: user is not allowed to do action [serverStatus] ...`, keeps
it in `summary.json`, and carries on without them.

Other adapters can supply their own by overriding
`DatabaseAdapter.serverMetrics()` (see [Writing an adapter](#writing-an-adapter)).

### Prometheus and OpenTelemetry

The telemetry web server serves the run's figures in the Prometheus text
format at `http://localhost:26669/metrics`, with no extra dependencies.
Point Prometheus at it, or an OpenTelemetry collector's `prometheus`
receiver to send them on to any OTLP backend:

```yaml
scrape_configs:
  - job_name: stampede
    scrape_interval: 15s
    static_configs:
      - targets: ['localhost:26669']
```

| Metric | Type | Labels |
|---|---|---|
| `stampede_operations_total`, `stampede_operation_failures_total`, `stampede_operations_skipped_total` | counter | `operation` |
| `stampede_response_time_seconds` (0.5, 0.95, 0.99, 0.999, plus `_sum` and `_count`) | summary | `operation`, `quantile` |
| `stampede_response_time_max_seconds` | gauge | `operation` |
| `stampede_service_time_seconds` (paced operations: the operation alone) | gauge | `operation`, `quantile` |
| `stampede_users_running`, `stampede_users_min`, `stampede_users_max` | gauge | |
| `stampede_users_started_total` | counter | |
| `stampede_threads_stalled_total`, `stampede_threads_abandoned_total`, `stampede_threads_recovered_total` | counter | |
| `stampede_threads_abandoned` (still stuck) | gauge | |
| `stampede_db_errors_total` | counter | `category` (timeout, connection, ...) |
| `stampede_db_records_written_total` | counter | |
| `stampede_db_server_*`, e.g. `stampede_db_server_connections_current`, `stampede_db_server_operations_reads_total` | gauge, counter | `server` |

The quantiles are over the run so far (after any warm-up), as on the
`/Stats` page, and are updated every `stats-interval`: set it to the
scrape interval or less. For per-second figures use `rate()`, e.g.
`rate(stampede_operations_total[1m])`. The watcher started on its own (see
[Run reports](#run-reports-on-the-telemetry-page)) serves `/metrics` too.

### Results log and statistics

* **Results log**: one line per operation (subject to `logoption`):
  `timestamp - PASS|FAIL - runMs - totalMs - info`, plus `MESSAGE:` lines.
  With a `rate`, `totalMs` is measured from the scheduled start (see below).
* **ResponseTimeStats**: count, failures, min, mean, p50, p90, p95, p99,
  p99.9, max and throughput for each operation name. Times are recorded in
  microseconds with [HdrHistogram](https://github.com/HdrHistogram/HdrHistogram)
  (3 significant digits), so sub-millisecond operations show real figures
  such as `0.183` ms, and the whole distribution is kept, not a sample, so
  p99.9 is accurate. These are printed as `STATS` lines, written to the log,
  and published as telemetry `stats.<op>.*`. For operations with a `rate`,
  the figures are response times, with service times as `stats.<op>.svc_*`
  (see below).
* **Telemetry**: `key: value` lines on the telemetry port, such as
  `testthread.3.counter`, `StressManager.maxusers` and `stats.create-order.p99`.
  You can also see them at `http://host:26669/` and `/telemetry.json`.

### Stalls and coordinated omission

When the system under test stalls, two things can go wrong with the results:
the stall can be hidden from the percentiles, and a thread can hang forever.
Stampede handles both.

**Timing from the schedule.** With a `<rate>`, each thread works to a
schedule. If one call stalls for 2 seconds, the calls that should have gone
out during those 2 seconds are sent as soon as it returns, so the offered
load is kept up. Each operation is timed from when it was *scheduled* to
start, not from when it was actually sent. Otherwise the operations queued
behind the stall would look fast and p99 would hide the stall (coordinated
omission). So each rate-paced operation has two times:

* **response time**: from the scheduled start, including any wait. This is
  what users would have seen, so it is the headline figure: `p50` ... `max`
  on the Stats page (the operation is marked **(rate)**), the `STATS` line
  and telemetry, and `totalMs` in the log.
* **service time**: the call alone: the **service** columns on the Stats
  page, `service p50=...` on the `STATS` line, `stats.<op>.svc_*`, and
  `runMs` in the log.

A big gap between the two means the system stalled. Without a `rate` there
is no schedule, so the figures are service times; use a `rate` when you
care about the latency users would see. Response times are not estimated
for runs without a rate: HdrHistogram can fill in "missing" samples from an
expected interval, but those would be guesses, not measurements.

After a stall, a thread sends every operation it missed as fast as it can,
so the offered load is kept up. To limit that burst, set `<max-backlog>` in
the test file: a thread more than that many operations behind skips the
oldest ones. Skipped operations are logged, counted (`skipped` on the Stats
page and `stats.<op>.skipped`) and not sent, so their wait is not in the
response times: read the two together.

**The stall watchdog.** It is on by default: an operation running longer
than 60 seconds counts as stalled. Change that with `max-time` in the stress
config (`0` turns it off), and override it in a test file with `<maxtime>`
(for example, minutes for a test that loads very large objects; `0` turns
it off for that test). One watchdog thread
watches every operation in flight:

1. **Stalled.** An operation that runs past its max time is logged as
   `STALLED`, with the thread's stack trace. The tester is asked to abort the
   call (database testers close the connection, unless it is shared) and
   the thread is interrupted. When the call returns, it is recorded as a
   failure, the connection is reopened and the thread carries on.
2. **Abandoned.** If the thread is still stuck `abandon-after` seconds later,
   it is logged as `ABANDONED` and given up on. Its slot is freed and a
   replacement user starts, so the load holds. If the call ever returns,
   it is logged as `RECOVERED` and the old thread ends.

A tester's start-up steps, connect and setup, are watched the same way and
recorded as `<operation>.connect` and `<operation>.setup`. A start-up step
that stalls and then fails ends that thread with a `connect stalled` or
`setup stalled` error, and the stress manager starts a replacement user.
A setup test (in `setup-locations`) that stalls and fails ends the run,
since the load cannot start without it.

Java cannot force-stop a blocked call, so an abandoned thread keeps its
memory until its call returns. Every one is logged and counted, and
`max-abandoned` can cap how many may be stuck at once. At the cap, stalled
threads keep their slots instead of being replaced.

Abandoned threads stay watched until their call returns. The thread status
page lists them in an **Abandoned threads** table below the thread table:
thread, test, test file, operation, when it started and was abandoned, how
long it has been running (updated every second), and, if it ever returns,
when it finished.

The watchdog checks once a second, or more often for tight limits (a
quarter of the smallest max time, down to 50 ms), so a stall is caught
within 25% of its limit: with `max-time` 1, between 1 and 1.25 seconds.

To see it happen, run `./run-mongo-local.sh --stall-demo`. In a 3-minute
run of the MongoDB tests, one simulated user (`SleepTester` with
`stall-after`) hangs on purpose for 60 seconds while the rest of the load
carries on. It is stalled at 5 s, abandoned and replaced at 20 s, and
recovers at 60 s. The stall and its failure are intentional (see the
comment at the top of `config/samples/mongodb/mongo-stall-demo-config.xml`).

Counts are published as `StressManager.stalled`, `StressManager.abandoned`,
`StressManager.abandoned_now` (still stuck) and `StressManager.recovered`,
and are shown on the Stats page. Set `max-time` above the client's own
timeouts (`timeout-ms`, `<timeout>`), so that the watchdog only catches what
those miss: real hangs, driver bugs and connection-pool starvation.

### Load profiles

`<rate>` paces each thread on its own, so the total load depends on how
many users run the test, and a thread that falls behind sends less. A
`<load>` profile instead sets the **total** rate for a test file, in
stages, shared by every user running it:

```xml
<load arrivals="poisson">
  <stage duration="2m"  rate="100"/>      <!-- hold 100 operations a second -->
  <stage duration="5m"  to-rate="500"/>   <!-- ramp from 100 to 500 -->
  <stage duration="10m" rate="500"/>      <!-- hold -->
  <stage duration="30s" rate="1500"/>     <!-- spike -->
  <stage duration="5m"  rate="500"/>      <!-- recovery -->
</load>
```

* `duration` is seconds, or a number with `s`, `m` or `h`. A stage with
  `rate` holds it; with `to-rate` it ramps from the previous stage's rate
  (or from its own `rate` when it has both). A rate of 0 pauses.
* `arrivals="poisson"` (the default) spaces starts at random, the way
  independent users arrive: real traffic comes in bursts, and a system
  that copes only with evenly spaced requests is found out.
  `arrivals="even"` spaces them exactly.
* The users are workers taking their start times from one shared
  schedule: the profile's rate is the total however many users there are.
  If they are all busy the schedule keeps its times, and the wait counts in
  the response times, so overload shows as rising response times rather
  than as quietly lighter load. When a test falls more than a second
  behind, a `BEHIND` event says so (add users, or the system cannot take
  that rate). `<max-backlog>` works as with `<rate>`.
* The test ends when its last stage does (`iterations` is ignored), and
  the run ends when every test's profile has. `max-minutes` still applies.
* Each stage start is logged as a `STAGE` event and marked on the report's
  charts.

`./run-mongo-local.sh --profile-demo` runs `mongo-profile-config.xml`: about
3 minutes of the MongoDB mix at 200 a second, ramping to 2000, holding, a
10-second spike to 6000 and recovery. Open the report it prints at the end
to see the throughput follow the stages and the response times react.

Waiting for a scheduled start is precise to a few microseconds: a plain
sleep wakes late (macOS lets a timer fire up to 25% late to save power, a
few milliseconds for an 80 ms sleep), which would be counted as response
time, so Stampede naps in shrinking steps and spins for the last 0.1 ms.

### Finding the breaking point

How much load can the system take? A breaking-point search steps a test's
rate up until a step fails, and reports the highest rate it held:

```xml
<!-- in the test file -->
<load arrivals="poisson">
  <search start="1000" step="50%" step-duration="15s" settle="3s" max-rate="100000"/>
</load>

<!-- in the stress config: what every step must meet -->
<slos>
  <slo operation="mongo-mix-break" p99-ms="20" error-rate="0.1%"/>
</slos>
```

* The rate starts at `start` and rises by `step` each step: an amount
  (`step="500"`), or a percentage (`step="50%"`: 1000, 1500, 2250 ...),
  up to `max-rate`. Each step holds its rate for `step-duration`.
* Each step is judged on **its own statistics**, from `settle` into the
  step (default: a fifth of the step, at most 5 s, so the change of rate
  settles first) to its end. It passes if it meets every `<slo>` and does
  at least 90% of its rate. Response times are measured from the schedule,
  so a system that cannot keep up shows rising response times too.
* The first step that fails is the **breaking point**: the run stops
  there, and prints and saves the result, e.g. `BREAKING POINT:
  mongo-mix-break held 7595/s; at 11393/s it failed: ... p99-ms 1225 ms
  (limit 20 ms)`. If every step passes, it says so: raise `max-rate`.
* Each step's verdict is logged as a `STEP` event (marked on the report's
  charts), and the run's `summary.json` has a `breaking_point` section with
  every step. The report shows them in a **Breaking point** table. Finding
  the break is the search's result, so the run's exit code is 0; the SLOs
  are checked per step, not over the whole run.
* "kept up with only ..." means the users could not start operations as
  fast as the step asked. Either the system is too slow (response times
  rise; see `BEHIND` events) or every user was busy: try more users
  (`max-users`) before blaming the system.
* One test in a run may have a `<search>`; other tests can run alongside it
  as background load.

`./run-mongo-local.sh --breaking-point` runs `mongo-breaking-point-config.xml`
against your local MongoDB: the MongoDB mix from 1000 operations a second,
50% more every 15 seconds, with 32 users, until p99 goes over 20 ms. It
takes at most about 3 minutes.

### Warm-up

```xml
<warm-up>60</warm-up>   <!-- in the stress config, seconds -->
```

leaves the first 60 seconds of load out of the statistics, SLOs, summary
and comparisons, so JIT compilation, new connections and cold caches do not
skew them. Those operations are still in `operations.csv.gz`, a
`WARM-UP END` event is logged, and the report shades the warm-up on its
charts.

## Database testing

The `org.stressframework.db` package tests databases without being tied to
any particular one. The testers deal only in generic **records**, which are
maps of field names to values, and an **adapter** connects them to a
specific database. Stampede includes a MongoDB adapter (`mongodb`, see
below) and an in-memory adapter (`memory`) for trying things out and for
tests. Adapters for other databases can be added in their own packages.

| Tester | Each iteration | Statistics |
|---|---|---|
| `SetupTester` | Runs adapter commands once (drop, create, indexes...). Usually listed in `setup-locations`. | `.command` |
| `LoadTester` | Inserts one batch of generated records (`<batchsize>`, default 100). Can generate queries from what it loaded. | `.insert-batch`, plus records/sec |
| `CRUDTester` | **lifecycle**: create, read and verify, update, read and verify, delete, confirm it's gone. **mix**: weighted read/update/insert/delete over this thread's records. | One per step: `.create`, `.read`, `.update`... |
| `QueryTester` | Runs one of several named queries, chosen by weight, and checks the result count is in range. | One per query name |

A test file names the adapter, the connection, the target and the record shape:

```xml
<stresstest>
  <testtype>CRUDTester</testtype>
  <adapter>memory</adapter>                 <!-- registered name or class name -->
  <connection>                              <!-- optional; overrides connectInfo.xml -->
    <uri>mongodb://localhost:27017</uri>
    <database>shop</database>
    <password>${DB_PASSWORD}</password>     <!-- from an environment variable -->
  </connection>
  <target>orders</target>                   <!-- table / collection / ... -->
  <iterations>1000</iterations>
  <parameters>
    <param name="field-config">fields.xml</param>
    <param name="mode">lifecycle</param>    <!-- or mix -->
    <param name="connection-mode">per-thread</param>
  </parameters>
  <record>
    <field name="_id"          type="long" key="true">${SEQ}</field>
    <field name="customer">${__NAME__}</field>
    <field name="qty"          type="int"  update="true">${__QUANTITY__}</field>
    <field name="address.city" update="true">${__CITY__}</field>
  </record>
</stresstest>
```

* **Field types:** `string`, `int`, `long`, `double`, `decimal`, `boolean`, `timestamp`, `date`, `uuid` or `auto`. Dotted names (`address.city`) become nested fields.
* **Built-in values:** `${SEQ}` (a sequence shared by all threads, so keys are unique; `sequence-start` sets its first value), `${UUID}`, `${THREAD}`, `${ITERATION}` and `${NOW}`. They can be mixed with data generator tokens and `A`/`N` patterns.
* **Connections:** `DatabaseConnectionInfo` combines a server from `connectInfo.xml` (threads are spread round-robin across servers and users) with the test file's `<connection>`. `DatabaseConnection` handles opening, closing, health checks and reconnecting after connection failures. Each connect is timed as `<operation>.connect`.
* **`connection-mode`:** `per-thread` (the default unless the adapter prefers another; MongoDB prefers `shared`), `shared` (one client for all threads with the same settings; the adapter must be thread-safe) or `per-iteration` (a new connection every operation, for testing connection storms). Set it with the connection, in the connect file or the test's `<connection>` (`<connection-mode>per-thread</connection-mode>`), so it is changed in one place; a test's own `connection-mode` parameter wins.
* **Error categories:** failures are counted as `TIMEOUT`, `CONNECTION`, `DUPLICATE_KEY`, `CONFLICT`, `AUTHENTICATION`, `VERIFICATION` or `OTHER`. They're published as telemetry `db.errors.<category>` and shown in the results log.

### Query generation

Any database tester can generate queries from real data. It's optional: add
`<query-generation>` to the test file. Every query is built from an actual
record, using that record's own values, so it's valid for the data and
returns results. Queries run once to check this, and any that return
nothing are dropped.

```xml
<query-generation>                   <!-- present = on; enabled="false" turns it off -->
  <kinds>all</kinds>                 <!-- simple | complex | all, or a list of the kinds below -->
  <count>20</count>                  <!-- queries to generate -->
  <sample-size>500</sample-size>     <!-- records sampled to build them from -->
  <output>${STRESS_HOME}/target/generated-queries.xml</output>   <!-- optional -->
  <weight>10</weight>                <!-- CRUDTester mix: weight of the query operation -->
  <seed>42</seed>                    <!-- optional: the same queries every run -->
</query-generation>
```

| Kind | Builds | |
|---|---|---|
| `key` | the key field equals a value | simple |
| `eq` | one field equals a value | simple |
| `range` | a field between two values (numbers, dates) | simple |
| `prefix` | a string field starts with... | simple |
| `and` | two fields equal values | complex |
| `and-range` | a field equals a value and another is in a range | complex |
| `or` | one condition or another | complex |
| `in` | a field equals any of several values | complex |
| `top` | a filter, sorted by a number or date, first 10 | complex |
| `group` | a filter, grouped by a field with a count per group | complex |

Nested fields are used by their dotted path. Each adapter's query dialect
writes the queries in its own language and leaves out the kinds it can't
express. The in-memory adapter supports `key`, `eq`, `range`, `and` and
`and-range`; MongoDB supports all of them.

What each tester does with it:

| Tester | With `<query-generation>` |
|---|---|
| `LoadTester` | Samples what all its threads load. When the last loader finishes, it generates queries, logs them and writes them to `<output>` as a `<queries>` file. |
| `QueryTester` | At start-up, samples records already in the target, generates queries and adds them to its mix (with or without hand-written `<queries>`). |
| `CRUDTester` | Lifecycle mode: after the update is read back, a query generated from that record must find it. Mix mode: a weighted `query` operation does the same with a random live record. Stats are per kind (`.query-eq`, `.query-range`...). This checks that queries and indexes see writes under load. |

`QueryTester` can run a generated file with `<queries file="..."/>` or the
`query-file` parameter. If the loader is still running, set
`query-file-wait` to the number of seconds to wait for the file.

### MongoDB

`<adapter>mongodb</adapter>` (`org.stressframework.db.mongodb`, using the
official MongoDB Java driver). Targets are collections, records are
documents and dotted names are nested fields.

```xml
<adapter>mongodb</adapter>
<connection>
  <uri>mongodb://localhost:27017</uri>      <!-- or mongodb+srv://... for Atlas; URI options work too -->
  <database>shop</database>
  <username>stampede</username>
  <password>${MONGODB_PASSWORD}</password>
  <options>
    <option name="max-pool-size">50</option>
    <option name="write-concern">majority</option>
  </options>
</connection>
<target>orders</target>
<parameters>
  <param name="connection-mode">shared</param>  <!-- one MongoClient for all threads -->
</parameters>
```

* **Connection options:** `max-pool-size`, `min-pool-size`, `max-wait-ms`, `server-selection-timeout`, `write-concern`, `journal`, `read-preference`, `read-concern`, `retry-writes` and `retry-reads`, plus those under *Connecting to MongoDB* below. Also the standard `connect-timeout`, `timeout` (socket read) and `tls`. Options can also go in a `connectInfo.xml` server entry, as `config/samples/mongodb/connectInfo.xml` does.
* **Keys:** use `_id` as the key field. With any other key field, the adapter creates a unique index on it the first time it uses the collection. Target option `key-index=false` turns that off.
* **Queries** are Extended JSON, in one of three forms. A string that is exactly `:name` is replaced by the typed parameter `name`, so numbers and dates keep their type and nothing is spliced into the JSON text:

  | Form | Example |
  |---|---|
  | Filter | `{"status": ":status", "qty": {"$gte": ":min"}}` |
  | Find with options | `{"filter": {...}, "sort": {"ordered": -1}, "limit": 20, "projection": {...}, "skip": 0, "hint": {...}}` |
  | Aggregation | `[{"$match": {...}}, {"$group": {"_id": "$address.city", "n": {"$sum": 1}}}]` |

  Every result is read from the cursor, so the full cost of the query is measured.
* **Setup commands:** `ping` (logs the round-trip time), `create`, `drop`, `clear`, `count`, `drop-database`, `index {"field": 1}`, `unique-index {...}`, `drop-indexes`, `command {...}` (any database command), and the Atlas Search commands below.
* **Errors:** driver exceptions and server codes map to the categories (E11000 is `DUPLICATE_KEY`, WriteConflict is `CONFLICT`, server selection and socket timeouts are `TIMEOUT`, and so on).
* **Testing against a server:** `STAMPEDE_MONGODB_URI=mongodb://localhost:27017 mvn verify` also runs the adapter contract tests and the MongoDB tester tests against that server, in the databases `stampede_contract` and `stampede_testers`. CI does this against MongoDB 7.0 and 8.0.

#### Connecting to MongoDB

* **Connect time is real.** The driver connects lazily, so the adapter pings when it opens (`verify-connection`, default true). Wrong hosts or passwords therefore fail at once, as `CONNECTION`, `TIMEOUT` or `AUTHENTICATION`, and `.connect` measures a real round trip.
* **One client, many threads.** A MongoClient is thread-safe and has its own connection pool (up to `max-pool-size`, which defaults to 100). For this reason the adapter prefers `connection-mode` `shared`. With `per-thread`, keep `max-pool-size` small. The MongoDB samples set `per-thread` on purpose, once in each connection file (`connectInfo.xml`, `connectInfo-atlas.xml`): a client per user, so a stress run opens many connections on the server, as many separate applications would. `max-connecting` limits how fast a pool opens connections (the driver's default is 2).
* **No reconnect storms.** The driver recovers from network errors and primary elections by itself. Testers therefore don't close and reopen the client after a connection error.
* **Credentials:** `<username>` and `<password>` need no URL-encoding. In a URI, special characters must be percent-encoded. `auth-source` defaults to the URI's `authSource`, else `$external` for X.509, PLAIN (LDAP), GSSAPI (Kerberos) and AWS, else `admin`. `auth-mechanism` picks one explicitly.
* **Replica sets:** connecting to one member makes the driver connect to the hostnames in the replica set's own configuration. If those don't resolve from the test machine (Docker, or a single-node replica set), use `direct-connection` (or `?directConnection=true`). `replica-set` requires a set name.
* **TLS:** `tls`, `tls-ca-file` (a PEM file with a private or self-signed CA), `tls-keystore` and `tls-keystore-password` (a PKCS#12 client certificate for X.509), and `tls-allow-invalid-hostnames`. `mongodb+srv://` turns TLS on by itself.
* Other options: `max-idle-ms`, `compressors` (`zlib`), `app-name` (shows in the server logs).

#### Local MongoDB or Atlas

Step-by-step guide for a local server (install, run, what runs, reading the results): [config/samples/mongodb/README.md](config/samples/mongodb/README.md).

The same tests run against either. Only the connection file changes:

```bash
# local (config/samples/mongodb/connectInfo.xml: mongodb://localhost:27017)
./run-mongo-local.sh               # starts a Homebrew-installed server if it is down
./run-mongo-local.sh --tests       # unit tests, including the ones that need a server
./run-mongo-local.sh --profile-demo  # a load profile: ramp, hold, spike (see Load profiles)

# Atlas: credentials come from environment variables, never from a file
export ATLAS_URI='mongodb+srv://cluster0.abcde.mongodb.net' ATLAS_USER=stampede ATLAS_PASSWORD='...'
./run-mongo-atlas.sh               # the same tests, through connectInfo-atlas.xml
./run-mongo-atlas.sh --search      # Atlas Search sample
./run-mongo-atlas.sh --tests
```

Add `--build` after changing the code, to rebuild the jar first. Both scripts run `run-sample.sh`, which is the same as:
`./run-sample.sh -s config/samples/mongodb/mongo-stress-config.xml [-c config/samples/mongodb/connectInfo-atlas.xml]`.

What's different about Atlas:

* **Network Access.** Atlas only accepts connections from IP addresses on the project's access list. A machine that isn't listed just times out. The adapter recognizes Atlas (`mongodb+srv://` or `*.mongodb.net`) and points at the likely cause when a connection fails: the access list, a paused cluster or SRV DNS. For a local server it suggests checking that `mongod` is running.
* **Database users** are created under Database Access and are separate from your Atlas login. On Atlas, "Read and write to any database" can't drop a database, and the samples and the server tests drop theirs to start fresh. So also give the user `dbAdmin` on the Stampede databases. That's narrower than making it an Atlas admin:

  ```bash
  atlas dbusers create readWriteAnyDatabase,dbAdmin@stampede_shop,dbAdmin@stampede_testers,dbAdmin@stampede_contract \
    --username stampede --password "$ATLAS_PASSWORD"
  ```

  In the Atlas UI, add the same roles under Database Access → Edit → Specific Privileges.
* **Credentials** in `connectInfo-atlas.xml` are `${ATLAS_URI}`, `${ATLAS_USER}` and `${ATLAS_PASSWORD}`. A variable that isn't set is reported by name, rather than turning into a confusing authentication error.
* **Tiers.** Free (M0) and Flex clusters cap connections (M0: 500) and throttle throughput, so tests against them measure the tier's limits. Use a dedicated cluster (M10 or larger) for performance numbers, and keep the number of clients times `max-pool-size` under the tier's connection limit.
* **Latency.** Every time includes the network round trip; the setup `ping` command logs it. To measure the database rather than the internet, run the test machine in the cluster's cloud region.
* **TLS and SRV** come with `mongodb+srv://` and need no settings. The Atlas sample allows 15 seconds for server selection, to cover DNS and the TLS handshake.
* **Elections and maintenance.** Atlas restarts nodes for maintenance and upgrades. The driver retries writes and reads and finds the new primary itself, so these appear as brief latency spikes rather than failures.
* **Atlas Search and Vector Search** are Atlas-only. They also work with a local Atlas deployment from the Atlas CLI, but not with the community server. Setup commands are `search-index name {definition}`, `vector-index name {definition}`, `wait-search-index name [seconds]` and `drop-search-index name`. Indexes build in the background, so the setup waits until they can be queried. Queries are ordinary pipelines starting with `$search`, `$searchMeta` or `$vectorSearch`. See `search-setup.xml`, `query-search.xml` and `atlas-search-config.xml`.
* **CI:** the optional `MongoDB Atlas` job runs every test against a cluster when the repository secret `STAMPEDE_ATLAS_URI` (a full `mongodb+srv://user:password@...` URI) is set. It never runs for pull requests. Use a throwaway test cluster, because GitHub's runners have changing IP addresses and need to be allowed in.

#### MongoDB testers

`MongoLoadTester`, `MongoCRUDTester` and `MongoQueryTester` extend the
generic testers and default to `<adapter>mongodb</adapter>`. Everything
above still applies, including weights, verification and query
generation. They add MongoDB's own features:

| Tester | Adds |
|---|---|
| `MongoLoadTester` | **Directory loading:** the `load-directory` parameter loads every `.json` (one document, an array, or one per line), `.jsonl`, `.ndjson` and `.bson` (mongodump) file, gzipped or not. mongodump's `*.metadata.json` files are skipped. All threads share the files, each document is loaded once, and the run ends when the files run out. `file-pattern`, `recursive` and `max-batches` narrow it down. Other parameters: `insert-mode` `many` or `one`, `ordered` (default false: rejected documents, such as duplicates, are counted by category and the rest still load), `bypass-document-validation`, `measure-bytes` (MB/sec), `write-concern` and `journal`. |
| `MongoCRUDTester` | `create-style` `insert` or `upsert`. `update-style` `set`, `inc` ($inc by the difference), `replace` (replaceOne) or `find-and-modify` (findOneAndUpdate; the returned document is checked). `delete-style` `delete` or `find-and-delete`. `transactions` puts each write in a multi-document transaction; it needs a replica set and is checked at start-up. `causal-consistency` gives read-your-writes, even from secondaries. Also `write-concern`, `read-preference` and `read-concern`. |
| `MongoQueryTester` | Per-query attributes, which can also be set for every query as test parameters: `type` `count` or `distinct` (with `field`), `max-time-ms`, `batch-size`, `allow-disk-use`, `comment`, `read-preference`, `explain` (logs the plan once at start-up: stages, keys and documents examined) and `require-index` (fails at start-up on a collection scan). |

Transactions on one machine: start `mongod --replSet rs0`, run
`rs.initiate()` once in mongosh, and set `direct-connection` to true.

Samples: `config/samples/mongodb/`. `./run-sample.sh -s config/samples/mongodb/mongo-stress-config.xml` runs them all against the server in `config/samples/mongodb/connectInfo.xml` (`mongodb://localhost:27017`).

### Writing an adapter

Implement `org.stressframework.db.DatabaseAdapter`, which has these methods:
`open`, `ping`, `insert`, `insertBatch` (optional), `read`, `update`,
`delete`, `query`, `execute` (optional), `classify`, `serverMetrics`
(optional: the server's own statistics, see
[Database server metrics](#database-server-metrics)) and `close`. Then list
your class in `META-INF/services/org.stressframework.db.DatabaseAdapter`.
The adapter is given a `DatabaseConnectionInfo` and never reads config files
itself. Extend `AbstractDatabaseAdapterContractTest` (in the test sources)
to check your adapter against the behaviour the testers rely on.
`db.memory.InMemoryAdapter` is the reference implementation, and
`db.mongodb.MongoDbAdapter` is a full one for a real database.

Samples: `config/samples/db/`. See `config/samples/README.md` for an index of every sample.

## Test data generation

`TextTemplateParser` (JSON, SQL, CSV, HTTP, any text) and
`XmlTemplateParser` fill templates with generated values. Fields are
configured in an XML file (see `config/samples/templates/fields.xml`):

| Field class | Generates |
|---|---|
| `SequenceField` | unique increasing IDs, formatted (`ORD-%08d`) |
| `IntegerField` | random integer in min..max |
| `WordListField` / `PathField` | random words or `/a/b/c` paths from a list |
| `NameField` / `EmailField` | a person's name, and an email address derived from it in the same document |
| `DateTimeField` | now, now ± range, or an explicit range, in any format and zone |
| `YesNoField` | YES/NO, Yes/No, Y/N or true/false |

A value that is not a field token but consists only of `A`, `a`, `N` and
separators is treated as a pattern. For example, `AAA-NNNN` produces
something like `QXT-0417`. To add your own field, implement `ParseField`
(or extend `BaseParseField`) and give its fully qualified class name in
`<class>`.

```sh
java -cp "target/stampede-1.0-SNAPSHOT.jar:target/lib/*" org.stressframework.datagen.TextTemplateParser \
     config/samples/templates/fields.xml config/samples/templates/order.json 3
```

## Other utilities

| Package | Contents |
|---|---|
| `validation` | `Validator`, `RetryingValidator` (eventual consistency), `CompletionNotifier`, `ValidationManager` |
| `monitor` | `HostMonitor` (CPU, load and memory, plus a watched process's RSS/VSZ and restarts, published as telemetry), `ClusterMonitor` (aggregates several HostMonitors) |
| `telemetry` | `TelemetryServer`, `TelemetryReader` (client with reconnect), `TelemetryWatcher` (HTTP) |
| `command` | `CommandProcessor` / `CommandHandler` (add your own commands), `CommandClient` |
| `util` | `Tail` (follow a log file), `XmlUtils` (XXE-safe parsing), `PathExpander`, `RandomUtils`, `TimeUtils` |

## License

Copyright 2003-2026 Larry Ratcliff. Licensed under the Apache License,
Version 2.0; see `LICENSE` and `NOTICE.txt`.
