# Homer on a small host

Keep the Temurin 25 image for now. For a lightly used dashboard, try the
following runtime settings in staging. They require no build changes.

```sh
docker run --rm -e HOMER_DEMO=true -p 127.0.0.1:5205:8080 \
  -e JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=2 -Xms16m -Xmx128m -XX:+UseSerialGC -XX:TieredStopAtLevel=1" homer
```

This limits the heap, uses a single GC thread and stops at the first tier of
JIT compilation. The heap cap leaves native allocations such as Netty buffers,
thread stacks and code outside it. ActiveProcessorCount changes JVM ergonomics
and thread pool sizing. Use container limits separately to enforce a budget.

## Demo measurements

Median of three fresh processes per row, Linux x86-64, same executable jar,
two processors reported to Java. CPU includes startup, the first successful
HTML response, 100 more sequential requests, five idle seconds and shutdown.
Peak RSS covers the whole Java process. Builds and tests shared the host, so
wall time varied substantially. The smaller heap runs followed the other runs.

| Runtime | Heap | GC and JIT | CPU seconds | Peak RSS MiB |
| --- | --- | --- | ---: | ---: |
| Temurin 25.0.5.1 | 256m max | defaults | 6.14 | 203.5 |
| GraalVM Community 25.0.2 | 256m max | defaults | 6.45 | 266.3 |
| Temurin | 256m max | Serial, tier 1 | 3.44 | 168.4 |
| Temurin | 16m initial, 128m max | Serial, tier 1 | 3.41 | 96.7 |

GraalVM in JVM mode can run the existing jar. The tested Community image
had an older patch level, so this compares two available distributions.
The demo skips Hearth's live Home Assistant connection and metrics startup.
Before adopting the smaller profile, replay live event bursts, reconnects,
SSE clients and OTLP export in staging. Compare idle CPU, CPU per event, RSS
over a day, GC pauses and dashboard tail latency. Serial collections can
pause all requests and tier 1 can cost more CPU under sustained load.
Remove JAVA_TOOL_OPTIONS to revert the experiment.

## Reproduce

Run from the repository root on Linux with Python 3 and port 5205 free.
Set TEMURIN and GRAAL to the respective Java executables from
`eclipse-temurin:25-jre` and `ghcr.io/graalvm/jdk-community:25`.
Record `java -version` since the tags move. Repeat and rotate the order.

```sh
./kotlin package --format=executable-jar
python3 docs/measure-demo.py "$TEMURIN" -Xmx256m
python3 docs/measure-demo.py "$GRAAL" -Xmx256m
python3 docs/measure-demo.py "$TEMURIN" -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1
python3 docs/measure-demo.py "$TEMURIN" -Xms16m -Xmx128m -XX:+UseSerialGC -XX:TieredStopAtLevel=1
```

## Native Image

Native Image may reduce startup work and resident memory. It was not measured
here. Keep jar packaging and add a separate build stage with GraalVM Native
Image and a native toolchain per target architecture. Budget extra CI CPU
and memory for ahead-of-time compilation. Verify reachability metadata for
Netty native transports, Logback configuration, service providers and OTLP
autoconfiguration. Exercise live and demo paths with the tracing agent,
review the metadata and test the compiled binary on both paths. The existing
demo smoke test alone cannot validate the live integration.
