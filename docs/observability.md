# Homer in New Relic

Set these in the running container, using the New Relic ingest license key from the secret store.
For an EU account use `https://otlp.eu01.nr-data.net`.

```
OTEL_EXPORTER_OTLP_ENDPOINT=https://otlp.nr-data.net
OTEL_EXPORTER_OTLP_HEADERS=api-key=<license-key>
```

Restart Homer and open the dashboard. The service name defaults to `Homer`.
For these endpoints the SDK defaults to HTTP/protobuf with gzip, delta metrics and exponential histograms.
Explicit OTEL settings take precedence. For a collector use its own endpoint and protocol.
Separate trace and metric endpoints also work with the full signal paths.

Set `OTEL_LOGS_EXPORTER=otlp` to also send Logback events at INFO and above. Console output stays enabled.
Use `OTEL_EXPORTER_OTLP_LOGS_ENDPOINT` for a separate destination (include `/v1/logs` for HTTP).
Review messages and exceptions for sensitive data before enabling export. Span filtering does not redact logs.
Without an endpoint, export is disabled.

After a minute check both queries in New Relic.

```sql
FROM Span SELECT count(*) WHERE service.name = 'Homer' FACET name SINCE 15 minutes ago
```

```sql
FROM Metric SELECT uniques(metricName) WHERE service.name = 'Homer' SINCE 15 minutes ago
```

Expect JVM metrics, dashboard HTTP requests and, in live mode, automation metrics and HTTP polling.
Long-lived dashboard streams finish their spans on disconnect. Home Assistant's WebSocket traffic
is counted by event type and domain. The dashboard query is stripped and metric exemplars are disabled
to keep credentials out of telemetry. For a local check, run `python3 docs/check-otel.py` after packaging.
