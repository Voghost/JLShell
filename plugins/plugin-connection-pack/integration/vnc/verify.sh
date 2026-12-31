#!/bin/sh
# Optional developer check. No dependency on Maven or a running desktop.
set -eu
here=$(CDPATH='' cd "$(dirname "$0")" && pwd)
archive=$1
expected=62352c7795e231dfce044beb96156065a05a05c974e5de9e023d688d8ff675d7
actual=$(shasum -a 256 "$archive" | cut -d' ' -f1)
if [ "$actual" != "$expected" ]; then
    echo "Unexpected LibVNCServer archive checksum" >&2
    exit 1
fi

work=$(mktemp -d)
echo "Build and server logs in $work"
tar -xzf "$archive" -C "$work"
src="$work/libvncserver-LibVNCServer-0.9.15"
build="$work/build"
cmake -S "$src" -B "$build" -DCMAKE_POLICY_VERSION_MINIMUM=3.5 '-DCMAKE_C_FLAGS=-include unistd.h' \
    -DLIBVNCSERVER_INSTALL=OFF -DBUILD_SHARED_LIBS=OFF \
    -DWITH_ZLIB=OFF -DWITH_LZO=OFF -DWITH_JPEG=OFF -DWITH_PNG=OFF -DWITH_SDL=OFF \
    -DWITH_GTK=OFF -DWITH_LIBSSHTUNNEL=OFF -DWITH_THREADS=OFF -DWITH_GNUTLS=OFF \
    -DWITH_OPENSSL=OFF -DWITH_SYSTEMD=OFF -DWITH_GCRYPT=OFF -DWITH_FFMPEG=OFF \
    -DWITH_TIGHTVNC_FILETRANSFER=OFF -DWITH_IPv6=OFF -DWITH_WEBSOCKETS=OFF \
    -DWITH_SASL=OFF -DWITH_XCB=OFF -DWITH_EXAMPLES=OFF -DWITH_TESTS=OFF -DWITH_QT=OFF
cmake --build "$build" --target vncserver
cc -I"$src/include" -I"$build/include" "$here/memory-display.c" "$build/libvncserver.a" -o "$work/memory-display"
if [ "$#" -eq 3 ]; then
    cp="$work:$2:$3"
    javac --release 21 -cp "$cp" -d "$work" "$here/RfbProbe.java" "$here/VncViewProbe.java"
    "${TEST_JAVA:-java}" -Djava.awt.headless=true -cp "$cp" com.jlshell.connectionpack.vnc.VncViewProbe "$work/memory-display"
else
    cp="$work"
    javac --release 21 -d "$work" "$here/../../src/main/java/com/jlshell/connectionpack/vnc/RfbClient.java" "$here/RfbProbe.java"
fi
"${TEST_JAVA:-java}" -Djava.awt.headless=true -cp "$cp" com.jlshell.connectionpack.vnc.RfbProbe "$work/memory-display"
