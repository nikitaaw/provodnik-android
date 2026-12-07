#!/bin/sh
# Сборка APK без Gradle и aapt2: javac -> d8 -> AXML + resources.arsc -> zip -> apksigner.
set -e
cd "$(dirname "$0")"

SDK=${SDK:-/root/android-sdk}
AJAR=$SDK/platforms/android-35/android.jar
D8=$SDK/build-tools/34.0.0/lib/d8.jar
SIGNER=$SDK/build-tools/34.0.0/lib/apksigner.jar

rm -rf build/classes build/dex build/unsigned.apk
mkdir -p build/classes build/dex

echo "== javac"
javac -source 8 -target 8 -bootclasspath "$AJAR" -classpath "$AJAR" \
      -encoding UTF-8 -d build/classes $(find src -name '*.java')

echo "== d8"
java -cp "$D8" com.android.tools.r8.D8 --release --min-api 26 --lib "$AJAR" \
     --output build/dex $(find build/classes -name '*.class')

echo "== resources"
python3 tools/icon.py build/icon.png
python3 tools/arsc.py build/resources.arsc > /dev/null
python3 tools/axml.py build/AndroidManifest.xml > /dev/null

echo "== zip"
python3 - <<'PY'
import struct
import zipfile

def add(zf, name, path, compress, align=1):
    zi = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
    zi.compress_type = zipfile.ZIP_DEFLATED if compress else zipfile.ZIP_STORED
    if align > 1:
        pos = zf.fp.tell()
        pad = (-(pos + 30 + len(name.encode()))) % align
        if pad:
            if pad < 4:
                pad += 4
            zi.extra = b"\x00\x00" + struct.pack("<H", pad - 4) + b"\x00" * (pad - 4)
    zf.writestr(zi, open(path, "rb").read())

with zipfile.ZipFile("build/unsigned.apk", "w") as zf:
    add(zf, "AndroidManifest.xml", "build/AndroidManifest.xml", True)
    # resources.arsc обязан лежать без сжатия и с выравниванием 4 (targetSdk 30+)
    add(zf, "resources.arsc", "build/resources.arsc", False, align=4)
    add(zf, "res/drawable/icon.png", "build/icon.png", True)
    add(zf, "classes.dex", "build/dex/classes.dex", True)

# контроль: манифест и arsc на месте, arsc выровнен
with open("build/unsigned.apk", "rb") as f:
    data = f.read()
off = 0
while off < len(data):
    if data[off:off + 4] != b"PK\x03\x04":
        break
    nlen, elen = struct.unpack_from("<HH", data, off + 26)
    name = data[off + 30:off + 30 + nlen].decode()
    dstart = off + 30 + nlen + elen
    if name == "resources.arsc":
        assert dstart % 4 == 0, "resources.arsc не выровнен: %d" % dstart
        assert struct.unpack_from("<H", data, off + 8)[0] == 0, "resources.arsc сжат"
        print("resources.arsc: offset %d, stored" % dstart)
    off = dstart + struct.unpack_from("<I", data, off + 18)[0]
PY

echo "== sign"
[ -f build/debug.keystore ] || keytool -genkeypair -keystore build/debug.keystore \
  -storepass android -keypass android -alias androiddebugkey \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Android Debug,O=Android,C=US" > /dev/null 2>&1
java -jar "$SIGNER" sign --ks build/debug.keystore --ks-pass pass:android \
     --key-pass pass:android --min-sdk-version 26 \
     --out build/provodnik.apk build/unsigned.apk

java -jar "$SIGNER" verify --min-sdk-version 26 build/provodnik.apk
ls -l build/provodnik.apk
