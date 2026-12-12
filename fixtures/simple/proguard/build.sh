#!/bin/sh
set -eu

PROJECT_ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../../.." && pwd)
cd "$PROJECT_ROOT"

mvn -q -f fixtures/simple/proguard/pom.xml   org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath
PROGUARD_CP=$(cat fixtures/simple/proguard/target/proguard.classpath)
java -cp "$PROGUARD_CP" proguard.ProGuard @fixtures/simple/proguard/proguard.pro
