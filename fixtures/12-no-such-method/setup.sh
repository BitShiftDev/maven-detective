#!/usr/bin/env bash
# Legt im lokalen Repository ($1) drei kleine Bibliotheken an, die einen NoSuchMethodError im Test erzwingen:
#   text-util 1.0  Text.upper(String)
#   text-util 2.0  Text.upper(String) + Text.shout(String)
#   greeter   1.0  Greeter.greet(String) ruft Text.shout – kompiliert gegen text-util 2.0, das seine POM verlangt
# Die Fixture deklariert text-util 1.0 direkt; der nähere Pfad gewinnt, 2.0 wird verdrängt.
# Kompiliert mit dem javac aus dem PATH (Java 8+), -source/-target 8 statt --release für javac 8.
set -euo pipefail
repo="$1"
work="$(mktemp -d "${TMPDIR:-/tmp}/md-fixture12.XXXXXX")"
trap 'rm -rf "$work"' EXIT
g=com/example/fixture

# $1 artifactId, $2 Version, $3 Quellordner, $4 Classpath (leer = keiner), $5 Dependencies als POM-Ausschnitt
install() {
  local dir="$repo/$g/$1/$2" classes="$work/$1-$2"
  mkdir -p "$dir" "$classes"
  # -Xlint:-options: neuere javac warnen sonst vor -source 8
  # shellcheck disable=SC2046
  javac -Xlint:-options -source 8 -target 8 -encoding UTF-8 ${4:+-cp "$4"} -d "$classes" $(find "$3" -name '*.java')
  jar cf "$dir/$1-$2.jar" -C "$classes" .
  cat > "$dir/$1-$2.pom" <<POM
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.example.fixture</groupId><artifactId>$1</artifactId><version>$2</version>
  <dependencies>$5</dependencies>
</project>
POM
}

mkdir -p "$work/src/util1/fixture/util" "$work/src/util2/fixture/util" "$work/src/greeter/fixture/greeter"
cat > "$work/src/util1/fixture/util/Text.java" <<'JAVA'
package fixture.util;

public final class Text {
    public static String upper(String s) {
        return s.toUpperCase();
    }
}
JAVA
cat > "$work/src/util2/fixture/util/Text.java" <<'JAVA'
package fixture.util;

public final class Text {
    public static String upper(String s) {
        return s.toUpperCase();
    }

    public static String shout(String s) {
        return upper(s) + "!";
    }
}
JAVA
cat > "$work/src/greeter/fixture/greeter/Greeter.java" <<'JAVA'
package fixture.greeter;

import fixture.util.Text;

public final class Greeter {
    public static String greet(String name) {
        return Text.shout("Hallo " + name);
    }
}
JAVA

install text-util 1.0 "$work/src/util1" "" ""
install text-util 2.0 "$work/src/util2" "" ""
install greeter 1.0 "$work/src/greeter" "$repo/$g/text-util/2.0/text-util-2.0.jar" \
  "<dependency><groupId>com.example.fixture</groupId><artifactId>text-util</artifactId><version>2.0</version></dependency>"
