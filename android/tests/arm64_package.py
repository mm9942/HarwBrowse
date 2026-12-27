"""Verify the ARM64 preview artifact without installing or opening it."""
from struct import unpack_from
from zipfile import ZIP_STORED
from pathlib import Path
from zipfile import ZipFile
from hashlib import sha256
import xml.etree.ElementTree as ET

app = Path(__file__).resolve().parents[1] / "app/build"
apk = app / "outputs/apk/debug/app-debug.apk"
expected = {
    "libharw_app_adapter_ffi.so": "9e2c0a3a765c823fc9dd989556ff5b26abd4fcb777282b9f251f9a762e3d6e77",
    "libjnidispatch.so": "abc26e994517bcaa3309acdb0a27373864086c7569c89d3087b8626fada9ef06",
}
with ZipFile(apk) as z:
    for entry in z.infolist():
        if not entry.filename.endswith(".so"):
            continue
        data = z.read(entry)
        assert data[:6] == b"\x7fELF\x02\x01" and data[18:20] == b"\xb7\x00", entry
        offset = unpack_from("<Q", data, 32)[0]
        size, count = unpack_from("<HH", data, 54)
        loads = [unpack_from("<IIQQQQQQ", data, offset + i * size) for i in range(count)]
        loads = [p for p in loads if p[0] == 1]
        assert loads and all(p[-1] >= 16384 and (p[2]-p[3]) % 16384 == 0 for p in loads), entry
        if entry.compress_type == ZIP_STORED:
            with apk.open("rb") as raw:
                raw.seek(entry.header_offset + 26)
                lengths = unpack_from("<HH", raw.read(4))
                assert (raw.tell() + sum(lengths)) % 16384 == 0, entry
    for name, digest in expected.items():
        data = z.read("lib/arm64-v8a/" + name)
        assert data[:5] == b"\x7fELF\x02" and data[18:20] == b"\xb7\x00", name
        assert sha256(data).hexdigest() == digest, name
    assert {n.split("/")[1] for n in z.namelist() if n.startswith("lib/")} == {"arm64-v8a"}
    assert b"Apache-2.0" in z.read("assets/licenses/JNA-5.17.0.txt")
    assert b"Apache License" in z.read("assets/licenses/Apache-2.0.txt")
    dex = [z.read(n) for n in z.namelist() if n.endswith(".dex")]
    for cls in (b"uniffi/harw_app_adapter/LocalPreview", b"com/sun/jna/internal/Cleaner",
                b"dev/harwbrowse/SelectionActivity", b"androidx/webkit/WebStorageCompat"):
        assert any(cls in data for data in dex), cls
suites = [ET.parse(p).getroot() for p in (app / "test-results/testDebugUnitTest").glob("TEST-*.xml")]
totals = {k: sum(int(root.get(k)) for root in suites) for k in ("tests","errors","failures","skipped")}
assert totals["tests"] >= 35 and not any(totals[k] for k in ("errors","failures","skipped")), totals
print(totals, "ARM64 ELF, DEX and notices verified")
print(apk.stat().st_size, sha256(apk.read_bytes()).hexdigest())
