#!/usr/bin/env bash
set -euo pipefail
BASE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
cd "$BASE"; mkdir -p jars
fetch(){ local url=$1 file=$2 digest=$3; if [[ ! -f "$file" ]]; then curl --fail --silent --show-error --location "$url" -o "$file"; fi; printf '%s  %s\n' "$digest" "$file" | sha256sum -c -; }
fetch 'https://repo.maven.apache.org/maven2/org/jacoco/org.jacoco.agent/0.8.12/org.jacoco.agent-0.8.12-runtime.jar' jars/jacoco-agent.jar 115e8e6e6593ca3a9892dfef695df4d487c706e59e71e64dc0ab95716ee02622
fetch 'https://repo.maven.apache.org/maven2/org/jacoco/org.jacoco.cli/0.8.12/org.jacoco.cli-0.8.12-nodeps.jar' jars/jacoco-cli.jar 594c01125b84864a7fc5a9efab19b71b7de36b27346863f6d7cd0cd45400ceb0
fetch 'https://repo.maven.apache.org/maven2/org/eclipse/jdt/ecj/3.42.0/ecj-3.42.0.jar' jars/ecj.jar 29f6d3918ee02db4400c103bc25dd90a22491c3a395867d9393070cb96a7dd29
