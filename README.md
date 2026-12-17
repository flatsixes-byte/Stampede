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

While it runs:

```sh
telnet localhost 26666         # control port: help, status, stats, maxusers 8, shutdown ...
open http://localhost:26669/   # telemetry web page (also /telemetry.json)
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
| `SleepTester` | Simulated latency and failure rate. No dependencies; use it for trials and as a template. |
| `HttpTester` | Any HTTP endpoint (`java.net.http`). Supports a URL and body generated from templates, expected status and body, headers and basic auth. |
| `LoadTester`, `CRUDTester`, `QueryTester`, `SetupTester` | Generic database testers. See [Database testing](#database-testing). |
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
| `results-logfile` | `stress-results.log` | results log (`auto` in a test file refers to this) |
| `telemetry-port` | 26667 | `-1` disables, `0` picks any free port |
| `cmd-port` | 26666 | control port |
| `cmd-bind-address` | 127.0.0.1 | address the control port listens on |
| `watcher-port` | 26669 | HTTP telemetry page |
| `poll-interval` | 15 | seconds between manager polls |
| `stats-interval` | 60 | seconds between STATS lines and telemetry |
| `output-interval` | | seconds between thread-state dumps |
| `validation-threads` | 1 | size of the validation pool |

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

## Results and statistics

* **Results log**: one line per operation (subject to `logoption`):
  `timestamp - PASS|FAIL - runMs - totalMs - info`, plus `MESSAGE:` lines.
* **ResponseTimeStats**: count, failures, min, mean, p50, p90, p95, p99, max
  and throughput for each operation name. These are printed as `STATS`
  lines, written to the log, and published as telemetry `stats.<op>.*`.
* **Telemetry**: `key: value` lines on the telemetry port, such as
  `testthread.3.counter`, `StressManager.maxusers` and `stats.create-order.p99`.
  You can also see them at `http://host:26669/` and `/telemetry.json`.

## Database testing

The `org.stressframework.db` package tests databases without being tied to
any particular one. The testers deal only in generic **records**, which are
maps of field names to values, and an **adapter** connects them to a
specific database. Stampede includes an in-memory adapter (`memory`) for
trying things out and for tests. Adapters for specific databases, such as
MongoDB, can be added in their own packages.

| Tester | Each iteration | Statistics |
|---|---|---|
| `SetupTester` | Runs adapter commands once (drop, create, indexes...). Usually listed in `setup-locations`. | `.command` |
| `LoadTester` | Inserts one batch of generated records (`<batchsize>`, default 100). | `.insert-batch`, plus records/sec |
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
* **`connection-mode`:** `per-thread` (default), `shared` (one client for all threads with the same settings; the adapter must be thread-safe) or `per-iteration` (a new connection every operation, for testing connection storms).
* **Error categories:** failures are counted as `TIMEOUT`, `CONNECTION`, `DUPLICATE_KEY`, `CONFLICT`, `AUTHENTICATION`, `VERIFICATION` or `OTHER`. They're published as telemetry `db.errors.<category>` and shown in the results log.

### Writing an adapter

Implement `org.stressframework.db.DatabaseAdapter`, which has these methods:
`open`, `ping`, `insert`, `insertBatch` (optional), `read`, `update`,
`delete`, `query`, `execute` (optional), `classify` and `close`. Then list
your class in `META-INF/services/org.stressframework.db.DatabaseAdapter`.
The adapter is given a `DatabaseConnectionInfo` and never reads config files
itself. Extend `AbstractDatabaseAdapterContractTest` (in the test sources)
to check your adapter against the behaviour the testers rely on.
`db.memory.InMemoryAdapter` is the reference implementation.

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
