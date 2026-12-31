"""Linux CPU and RSS for a local dashboard demo. Supply the whole command."""
import http.client
import os
from pathlib import Path
import resource
import socket
import subprocess
import sys
import time


def cpu_seconds(pid):
    fields = Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()
    return (int(fields[11]) + int(fields[12])) / os.sysconf("SC_CLK_TCK")


def request(client):
    client.request("GET", "/?secret=demo")
    response = client.getresponse()
    if response.status != 200 or b"<html" not in response.read().lower():
        raise RuntimeError(f"Unexpected dashboard response ({response.status})")


def main():
    port = 5217
    with socket.socket() as sock:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.bind(("127.0.0.1", port))
    start = time.monotonic()
    env = dict(os.environ, HOMER_DEMO="true", PORT=str(port))
    proc = subprocess.Popen(sys.argv[1:], env=env, stdout=sys.stderr)
    try:
        client = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
        while True:
            if proc.poll() is not None or time.monotonic() - start > 90:
                raise RuntimeError("Demo failed to start")
            try:
                request(client)
                break
            except ConnectionRefusedError:
                client.close()
                time.sleep(0.035)
        ready = time.monotonic() - start
        for _ in range(500):
            request(client)
        samples = []
        before = cpu_seconds(proc.pid)
        for _ in range(2000):
            tick = time.monotonic()
            request(client)
            samples.append((time.monotonic() - tick) * 1000)
        work = cpu_seconds(proc.pid) - before
        client.close()
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=20)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()
            raise
    usage = resource.getrusage(resource.RUSAGE_CHILDREN)
    print(f"First HTML {ready:.3f}s, load CPU {work:.3f}s, p95 {sorted(samples)[1899]:.2f}ms")
    print(f"Total CPU {usage.ru_stime + usage.ru_utime:.3f}s, peak RSS {usage.ru_maxrss / 1024:.1f} MiB")


if __name__ == "__main__":
    main()
