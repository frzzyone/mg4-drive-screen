"""Patches the car's CarPlay app (com.allgo.carplay.service, AllgoCarplay_EH32.apk) to use the whole 1920 x 720
panel instead of 1920 x 640 placed 80 px down. Run on the APK pulled from the car; writes nothing to the car.

    python3 carplay720/patch.py AllgoCarplay_EH32.apk build/carplay720-unsigned.apk [60]

Changes (found by disassembly, not fixed offsets, so a firmware with the same code still patches):
  CarPlayService.createSession  const/16 640 -> 720   twice: touch Y range (sLogicalYMax) and setScreenInfo height
  CarPlayService.<init>         const/16 80  -> 90    SCREEN_HEIGHT_PHYSICAL (mm), keeps 244 mm x 90 mm ~ 1920:720
  res/layout/carplay_screen_layout.xml  SurfaceView height 640px -> 720px, marginTop 80px -> 0px
fps stays 30 unless the third argument is 60: CarPlayService.createSession setScreenInfo fps const/16 30 -> 60
(its log line "FRAMES_PER_SEC 30" is only text and stays). Undo on the car: `pm uninstall com.allgo.carplay.service` drops the update, SAIC's original returns.
"""
import hashlib, os, re, subprocess, sys, zipfile, zlib

SRC, OUT = sys.argv[1], sys.argv[2]
FPS = int(sys.argv[3]) if len(sys.argv) > 3 else 30
assert FPS in (30, 60), "fps: 30 or 60"
SDK = os.environ.get("ANDROID_HOME", "/opt/homebrew/share/android-commandlinetools")
BT = os.path.join(SDK, "build-tools", sorted(os.listdir(os.path.join(SDK, "build-tools")))[-1])
LAYOUT = "res/layout/carplay_screen_layout.xml"

# (method, original instruction bytes, patched bytes, how many in that method)
DEX_PATCHES = [
    ("com.allgo.carplay.service.CarPlayService.createSession:()I", 640, 720, 2),
    ("com.allgo.carplay.service.CarPlayService.<init>:()V", 80, 90, 1),
] + ([("com.allgo.carplay.service.CarPlayService.createSession:()I", 30, 60, 1)] if FPS == 60 else [])


def dex_fix(d):
    d = bytearray(d)
    d[12:32] = hashlib.sha1(d[32:]).digest()
    d[8:12] = zlib.adler32(bytes(d[12:])).to_bytes(4, "little")
    return bytes(d)


def patch_dex(name, data):
    tmp = f"/tmp/carplay720_{os.getpid()}.dex"
    open(tmp, "wb").write(data)
    dump = subprocess.run([f"{BT}/dexdump", "-d", tmp], capture_output=True, text=True, errors="replace").stdout
    os.remove(tmp)
    data, hits = bytearray(data), 0
    for method, old, new, count in DEX_PATCHES:
        m = re.search(r"\|\[[0-9a-f]+\] " + re.escape(method) + r"\n(.*?)(?:\n\s*\n|\n\s*catches)", dump, re.S)
        if not m:
            continue
        sites = re.findall(r"^([0-9a-f]{6}): (13[0-9a-f]{2} [0-9a-f]{4}) +\|[0-9a-f]+: const/16 v\d+, #int %d " % old,
                           m.group(1), re.M)
        assert len(sites) == count, f"{name} {method}: expected {count} const/16 #{old}, found {len(sites)}"
        for off, _ in sites:
            o = int(off, 16)
            assert data[o] == 0x13 and int.from_bytes(data[o + 2:o + 4], "little") == old
            data[o + 2:o + 4] = new.to_bytes(2, "little")
            print(f"  {name} {method.split('.')[-1]} @0x{o:x}: {old} -> {new}")
            hits += 1
    return (dex_fix(data), hits) if hits else (bytes(data), 0)


def patch_layout(x):
    # Binary XML attribute value: size 8, res0 0, type 0x05 (dimension), data = value << 8 | unit px (0).
    def dim(px): return b"\x08\x00\x00\x05" + (px << 8).to_bytes(4, "little")
    for old, new in ((640, 720), (80, 0)):
        assert x.count(dim(old)) == 1, f"layout: {old}px found {x.count(dim(old))} times"
        x = x.replace(dim(old), dim(new))
        print(f"  layout {old}px -> {new}px")
    return x


done = 0
with zipfile.ZipFile(SRC) as zin, zipfile.ZipFile(OUT, "w") as zout:
    for info in zin.infolist():
        data = zin.read(info)
        if re.fullmatch(r"classes\d*\.dex", info.filename):
            data, n = patch_dex(info.filename, data)
            done += n
        elif info.filename == LAYOUT:
            data = patch_layout(data)
            done += 2
        elif info.filename.startswith("META-INF/"):
            continue                                    # old signature; re-signed with the platform key
        zout.writestr(info, data, compress_type=info.compress_type)
assert done == (6 if FPS == 60 else 5), f"made {done} changes"
print(f"wrote {OUT} (unsigned; zipalign + apksigner with keys/platform.*)")
