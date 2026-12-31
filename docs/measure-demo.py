"""Linux, Python 3. Run once per fresh JVM from the repository root."""
import os
import resource
import socket
import subprocess
import sys
import time
from urllib.error import URLError
from urllib.request import urlopen

java, *flags = sys.argv[1:]
jar = "build/tasks/_Homer_executableJarJvm/Homer-jvm-executable.jar"
cmd = [java, "-XX:ActiveProcessorCount=2", *flags, "-jar", jar]
port = "5205"
with socket.socket() as sock:
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.bind(("127.0.0.1", int(port)))
start = time.monotonic()
url = f"http://127.0.0.1:{port}/?secret=demo"
proc = subprocess.Popen(cmd, env=dict(os.environ, PORT=port, HOMER_DEMO="true"),
                        stdout=sys.stderr)
try:
    for i in range(101):
        while True:
            if proc.poll() is not None or time.monotonic() - start > 90:
                raise RuntimeError("Demo exited or timed out")
            try:
                with urlopen(url, timeout=5) as response:
                    if response.status != 200 or b"<html" not in response.read().lower():
                        raise ValueError("Expected dashboard HTML")
                break
            except URLError as error:
                if i or not isinstance(error.reason, ConnectionRefusedError):
                    raise
                time.sleep(0.05)
        if i == 0:
            print("First HTML (s)", round(time.monotonic() - start, 2))
    time.sleep(5)
    if proc.poll() is not None:
        raise RuntimeError("Server exited during idle period")
finally:
    proc.terminate()
    try:
        proc.wait(timeout=10)
    except subprocess.TimeoutExpired:
        proc.kill()
        proc.wait()
        raise
usage = resource.getrusage(resource.RUSAGE_CHILDREN)
print("CPU (s)", round(usage.ru_utime + usage.ru_stime, 2),
      "peak RSS (MiB)", round(usage.ru_maxrss / 1024, 1))
