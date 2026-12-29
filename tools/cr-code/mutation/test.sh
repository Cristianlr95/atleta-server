#!/usr/bin/env bash
set -u
mkdir -p target/classes target/test-classes || exit 70
java -jar "$CR_ECJ" -21 -g -d target/classes src/main/java/com/atleta/demo/exception/*.java || exit 70
java -jar "$CR_ECJ" -21 -g -cp target/classes -d target/test-classes src/test/java/com/atleta/demo/exception/MessageTest.java || exit 70
if [[ ${1:-} == coverage ]]; then
  java -javaagent:"$CR_JACOCO_AGENT=destfile=target/jacoco.exec,append=false" -cp target/classes:target/test-classes com.atleta.demo.exception.MessageTest || exit 70
  mkdir -p target/site/jacoco
  java -jar "$CR_JACOCO_CLI" report target/jacoco.exec --classfiles target/classes --sourcefiles src/main/java --xml target/site/jacoco/jacoco.xml || exit 70
  exit 0
fi
out=$(java -cp target/classes:target/test-classes com.atleta.demo.exception.MessageTest 2>&1); rc=$?; printf '%s\n' "$out"; if [[ $rc == 0 ]]; then exit 0; fi
if [[ $out == *'CR_ASSERTION:'* ]]; then exit 1; fi
exit 70
