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

## Native Image and sustained requests

The demo compiled with GraalVM Community 25.0.2 on Linux x86-64-v3.
The successful build used 1,964 CPU seconds and 3.9 GiB peak RSS and
produced an 88 MiB executable. It ran alongside other compilers, so its
31-minute elapsed time depends heavily on this host.

The outer executable jar uses Spring Boot's nested loader. Compiling it
directly failed on NestedFileSystemProvider. Unpack the jar and pass the
actual application entry point. Netty's build-time initialization also
captured a Logback logger in the image heap. The experiment excludes the
HTTP codec initialization rules and initializes Netty at runtime.

From the repository root, after packaging, with GraalVM 25 and a C toolchain
installed, use a fresh build directory. GRAAL points to the Java executable
and NATIVE_IMAGE to the native-image executable.

```sh
set -eu
jar=build/tasks/_Homer_executableJarJvm/Homer-jvm-executable.jar
out=$(mktemp -d "$PWD/build/native.XXXXXX")
python3 docs/measure-demo.py "$GRAAL" "-agentlib:native-image-agent=config-output-dir=$out/meta" -Xmx256m
unzip -q "$jar" 'BOOT-INF/*' -d "$out"
"$NATIVE_IMAGE" --no-fallback --parallelism=4 -J-Xmx14g \
  "-H:ConfigurationFileDirectories=$out/meta" --enable-url-protocols=https \
  --exclude-config '.*netty-codec-http2?-.*[.]jar' 'META-INF/native-image/.*native-image[.]properties' \
  --initialize-at-run-time=io.netty -o "$out/homer" \
  -cp "$out/BOOT-INF/classes:$out/BOOT-INF/lib/*" io.github.qin_guan.homer.ApplicationKt
python3 docs/measure-load.py "$out/homer" -Xmx64m
python3 docs/measure-load.py "$TEMURIN" -XX:ActiveProcessorCount=2 -Xms16m -Xmx128m \
  -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -jar "$jar"
```

Keep port 5217 free. The probe checks one HTML response, warms up with
500 more, then times 2,000 sequential requests over a persistent connection.
Load CPU is the server's CPU in the last 2,000 requests. Peak RSS covers
its lifetime. The comparison uses three fresh processes per row. The host
also ran native builds on separate CPU affinity sets. Timing varied across
runs, so treat CPU rankings as directional.

| Profile | Median load CPU seconds | Median peak RSS MiB |
| --- | ---: | ---: |
| Temurin 25, Serial GC, tier 1, 16–128 MiB | 11.19 | 93.9 |
| Native, 128 MiB max | 4.35 | 98.6 |
| Native, 64 MiB max | 4.04 | 80.1 |

A second set of three runs per row tested smaller heaps.

| Profile | Median load CPU seconds | Median peak RSS MiB |
| --- | ---: | ---: |
| Temurin 25, Serial GC, tier 1, compact headers, 8–64 MiB | 10.08 | 93.0 |
| Native, 64 MiB max | 5.42 | 80.9 |
| Native, 32 MiB max | 5.66 | 76.7 |

For the compact header trial add `-XX:+UseCompactObjectHeaders` to the
Temurin command above and change the heap flags. Change only `-Xmx` on
the native executable. The 64 MiB native profile is a reasonable staging
candidate. The demo does not exercise real home activity, reconnections,
long-lived SSE clients or telemetry. Collect metadata on those paths and
validate them before considering production. Recheck the Netty workaround
on library updates.

A separate single-run screen used the same 500 + 2,000 request probe with
two reported CPUs and 16–128 MiB heaps. Peak RSS was 165 MiB for default
Temurin HotSpot, 116 MiB for G1 with tier 1, 231 MiB for GraalVM JVM mode,
170 MiB for Semeru OpenJ9 and 108 MiB for OpenJ9 with `-Xquickstart`.
OpenJ9 0.63.1 ran with `-Xshareclasses:none` to avoid persistent cache
effects. None beat Serial GC with tier 1 on both CPU and RSS in that screen.

## Oracle Ampere and Coolify

The current Temurin image provides linux/arm64. Build on ARM64 or use a
native ARM64 builder. Avoid amd64 emulation when measuring. Run the commands
above on an isolated staging host to collect Ampere results. Rebuild the
native executable there with a matching libc and check that the container's
health probe and shutdown work. The x86 binary cannot run directly on Ampere.

For the existing Dockerfile, set the JVM flags from the first section as
a runtime JAVA_TOOL_OPTIONS variable in Coolify. Start with a 256 MiB
container memory limit in staging and check peak usage, GC and OOM events.
Leave room for the old and new containers during deployments. Watch Docker
CPU throttling before adding a hard CPU quota. Keep the native build off
a resource-constrained production host.
