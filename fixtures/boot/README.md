# Spring Boot fixture

This Java 8 Spring Boot application exposes three endpoints:

- `GET /api/status`
- `GET /api/greeting?name=World`
- `GET /api/items`

Build the executable fat JAR with:

```bash
mvn -f fixtures/boot/pom.xml package
cp fixtures/boot/target/fixture-boot.jar fixtures/boot/fixture-boot.jar
```

Maven writes the build output to `target/fixture-boot.jar`; the copy at
`fixtures/boot/fixture-boot.jar` is the stable test fixture. The fat JAR
contains Maven metadata under
`META-INF/maven/tr.ibb.phoenix.fixture/fixture-boot/`.
