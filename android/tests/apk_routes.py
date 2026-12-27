"""Execute the DOM checks against the debug package without installing it."""
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile
import os
import subprocess
import sys

root = Path(__file__).resolve().parents[1]
with TemporaryDirectory() as temp, ZipFile(root/"app/build/outputs/apk/debug/app-debug.apk") as apk:
    for name in ("routes.js", "slots.js", "demo.html"):
        data = apk.read("assets/" + name)
        if data != (root/"app/src/main/assets"/name).read_bytes():
            raise ValueError("Packaged asset differs from source: " + name)
        (Path(temp)/name).write_bytes(data)
    subprocess.run([sys.executable, str(root/"tests/routes.py")],
                   env=dict(os.environ, HARW_ASSETS=temp), check=True, timeout=60)
