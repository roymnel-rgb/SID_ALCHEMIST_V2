#!/bin/sh
# Build the native library for this computer and run the core tests. Needs a JDK and g++.
set -e
cd "$(dirname "$0")/.."
OUT=$(mktemp -d)
C=app/src/main/cpp
R=$C/libresidfp
JNI="-I$JAVA_HOME/include -I$JAVA_HOME/include/linux"
mkdir -p "$OUT/obj"
for f in $C/lame/*.c; do gcc -O2 -fPIC -DHAVE_CONFIG_H -I$C/lame -c "$f" -o "$OUT/obj/$(basename "$f" .c).o"; done
g++ -std=c++17 -DHAVE_CXX17 -O3 -fPIC -shared -pthread $JNI -I$R/config -I$R/src -I$C/lame \
  $C/jni.cpp $R/src/*.cpp $R/src/resample/SincResampler.cpp $R/src/residfp/residfp.cpp "$OUT"/obj/*.o -lm -o "$OUT/libsidv2.so"
javac -d "$OUT" app/src/main/java/com/sidalchemist/v2/core/*.java tests/CoreTest.java
java -Djava.library.path="$OUT" -cp "$OUT" CoreTest "${1:-$OUT}" $2
