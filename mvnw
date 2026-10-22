#!/bin/sh
if [ -z "$JAVA_HOME" ]; then
  if [ -x "/usr/libexec/java_home" ]; then
    JAVA_HOME="$(/usr/libexec/java_home 2>/dev/null || true)"
    [ -n "$JAVA_HOME" ] && export JAVA_HOME
  fi
fi
if [ -z "$JAVA_HOME" ]; then
  if ! java -version >/dev/null 2>&1 && [ -d "/Applications/IntelliJ IDEA OSS.app/Contents/jbr/Contents/Home" ]; then
    export JAVA_HOME="/Applications/IntelliJ IDEA OSS.app/Contents/jbr/Contents/Home"
  fi
fi
MVN_BIN=$(find "$HOME/.m2/wrapper/dists" -name "mvn" -type f 2>/dev/null | head -n 1)
if [ -x "$MVN_BIN" ]; then
  exec "$MVN_BIN" "$@"
fi
if [ -x "/tmp/maven/bin/mvn" ]; then
  exec /tmp/maven/bin/mvn "$@"
fi
exec mvn "$@"
