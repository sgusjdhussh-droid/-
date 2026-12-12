#!/bin/sh
# Kotlin/JS needs Java during the build only. The published directory stays static.
set -eu
if ! java -version 2>&1 | grep -Eq 'version "(1[7-9]|2[01])\.'; then
  if [ "$(uname -s)-$(uname -m)" != Linux-x86_64 ]; then
    echo 'Install Java 17 or 21 to build the web client.' >&2
    exit 1
  fi
  runtime=$(mktemp -d)
  trap 'rm -rf "$runtime"' EXIT
  curl -fsSL --retry 2 -o "$runtime/java.zip" \
    'https://files.pythonhosted.org/packages/ab/91/7e856a437beabdcf100ceec6754ffa84f505c2e147b1dbdc2d0330ab39bd/jdk4py-17.0.9.2-0-py3-none-manylinux1_x86_64.whl'
  printf '%s  %s\n' d9e5235e110182b9291ea09da413309b19dcf12d104d9aa3624abe210e593d7c "$runtime/java.zip" | sha256sum -c -
  unzip -q "$runtime/java.zip" 'jdk4py/java-runtime/*' -d "$runtime"
  export JAVA_HOME="$runtime/jdk4py/java-runtime"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
npm run build
