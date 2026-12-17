#!/bin/sh
# Build the .deb for 64-bit Intel/AMD Linux (Zorin OS, Ubuntu). Needs a JDK (17 or newer), g++ and dpkg-deb.
set -e
cd "$(dirname "$0")/.."
VERSION=2.2.0
OUT=$(mktemp -d)
C=app/src/main/cpp
R=$C/libresidfp
: "${JAVA_HOME:=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
PKG=$OUT/pkg
LIB=$PKG/usr/lib/sid-alchemist-v2
mkdir -p "$OUT/obj" "$OUT/classes" "$LIB" "$PKG/DEBIAN" "$PKG/usr/bin" "$PKG/usr/share/applications" \
  "$PKG/usr/share/icons/hicolor/256x256/apps" "$PKG/usr/share/doc/sid-alchemist-v2"

for f in $C/lame/*.c; do gcc -O2 -w -fPIC -DHAVE_CONFIG_H -I$C/lame -c "$f" -o "$OUT/obj/$(basename "$f" .c).o"; done
g++ -std=c++17 -DHAVE_CXX17 -O3 -w -fPIC -shared -pthread \
  -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" -I$R/config -I$R/src -I$C/lame \
  $C/jni.cpp $R/src/*.cpp $R/src/resample/SincResampler.cpp $R/src/residfp/residfp.cpp "$OUT"/obj/*.o -lm \
  -o "$LIB/libsidv2.so"
strip --strip-unneeded "$LIB/libsidv2.so"

javac --release 17 -encoding UTF-8 -d "$OUT/classes" app/src/main/java/com/sidalchemist/v2/core/*.java \
  linux/src/com/sidalchemist/v2/linux/*.java
cp app/src/main/assets/vt323.ttf linux/icon.png "$OUT/classes/"
jar --create --file "$LIB/sid-alchemist-v2.jar" --main-class com.sidalchemist.v2.linux.App -C "$OUT/classes" .

cat > "$PKG/usr/bin/sid-alchemist-v2" <<'RUN'
#!/bin/sh
exec java -Djava.library.path=/usr/lib/sid-alchemist-v2 -jar /usr/lib/sid-alchemist-v2/sid-alchemist-v2.jar "$@"
RUN
chmod 755 "$PKG/usr/bin/sid-alchemist-v2"
cp linux/sid-alchemist-v2.desktop "$PKG/usr/share/applications/"
cp linux/icon.png "$PKG/usr/share/icons/hicolor/256x256/apps/sid-alchemist-v2.png"
cp LICENSE "$PKG/usr/share/doc/sid-alchemist-v2/copyright"
cp app/src/main/assets/vt323-OFL.txt "$PKG/usr/share/doc/sid-alchemist-v2/"
cat > "$PKG/DEBIAN/control" <<CONTROL
Package: sid-alchemist-v2
Version: $VERSION
Architecture: amd64
Maintainer: SID Alchemist <noreply@example.invalid>
Section: sound
Priority: optional
Depends: libc6 (>= 2.34), libstdc++6, libgcc-s1, openjdk-21-jre | openjdk-17-jre, xdg-utils
Description: MIDI to an 8-SID orchestra
 Turns a MIDI file into a Commodore 64 SID orchestra and saves it as MP3 or WAV.
CONTROL
dpkg-deb --build --root-owner-group "$PKG" "linux/sid-alchemist-v2_${VERSION}_amd64.deb"
echo "Needs glibc: $(objdump -T "$LIB/libsidv2.so" | grep -o 'GLIBC_[0-9.]*' | sort -Vu | tail -1)"
