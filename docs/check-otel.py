"""Run after ./kotlin package --format=executable-jar with Java 25 on PATH."""
import os
import subprocess
import threading
import time
import urllib.request
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

received = {"/v1/logs": bytearray(), "/v1/traces": bytearray(), "/v1/metrics": bytearray()}


class Collector(BaseHTTPRequestHandler):
    def do_POST(self):
        received[self.path].extend(self.rfile.read(int(self.headers["Content-Length"])))
        self.send_response(200)
        self.end_headers()


jar = next(Path(__file__).resolve().parents[1].glob("build/tasks/*_executableJarJvm/*-executable.jar"))
with HTTPServer(("127.0.0.1", 0), Collector) as server:
    threading.Thread(target=server.serve_forever, daemon=True).start()
    env = dict(PATH=os.environ["PATH"], HOMER_DEMO="true", PORT="18084",
               OTEL_EXPORTER_OTLP_ENDPOINT=f"http://127.0.0.1:{server.server_port}",
               OTEL_EXPORTER_OTLP_PROTOCOL="http/protobuf", OTEL_METRIC_EXPORT_INTERVAL="1000",
               OTEL_LOGS_EXPORTER="otlp", OTEL_BLRP_SCHEDULE_DELAY="300", OTEL_BSP_SCHEDULE_DELAY="300")
    app = subprocess.Popen(["java", "-jar", jar], env=env)
    try:
        for _ in range(100):
            assert app.poll() is None
            try:
                with urllib.request.urlopen("http://127.0.0.1:18084/?secret=demo&probe=private-canary", timeout=3) as response:
                    response.read()
                break
            except urllib.error.URLError:
                time.sleep(.2)
        for _ in range(50):
            if received["/v1/logs"] and received["/v1/traces"] and b"http.server.request.duration" in received["/v1/metrics"]:
                break
            time.sleep(.2)
        assert b"GET" in received["/v1/traces"]
        assert b"http.server.request.duration" in received["/v1/metrics"]
        assert b"jvm.memory.used" in received["/v1/metrics"]
        for body in received.values():
            assert b"Homer" in body and b"private-canary" not in body
    finally:
        app.terminate()
        app.wait(timeout=15)
        server.shutdown()
