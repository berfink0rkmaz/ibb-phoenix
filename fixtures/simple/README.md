# Simple fixture

Dependency-free Java library fixture for JAR analysis and decompilation.
Sources stay under `src/main/java`; the built artifact is `simple.jar`.

Build from the project root with Java 9 or later:

```bash
mkdir -p fixtures/simple/target/classes
javac --release 8 -d fixtures/simple/target/classes $(find fixtures/simple/src/main/java -name '*.java')
jar --create --file fixtures/simple/simple.jar -C fixtures/simple/target/classes .
```

`--release 8` emits Java 8 bytecode and uses the Java 8 API surface.

## Obfuscated fixture

Run `sh fixtures/simple/proguard/build.sh` from the project root to create
`fixtures/simple/obfuscated.jar`. The original `simple.jar` and Java sources
remain unchanged. The ProGuard mapping is written to
`fixtures/simple/proguard/mapping.txt`.
