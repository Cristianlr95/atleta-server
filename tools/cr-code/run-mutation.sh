#!/usr/bin/env bash
set -euo pipefail
KIT=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$KIT/../.." && pwd)
RUN=$(mktemp -d)
trap 'rm -rf -- "$RUN"' EXIT
mkdir -p "$RUN/src/main/java/com/atleta/demo/exception" "$RUN/src/test/java/com/atleta/demo/exception" "$RUN/home"
cp "$ROOT"/src/main/java/com/atleta/demo/exception/{MatchNotFoundException,RatingCalculationException}.java "$RUN/src/main/java/com/atleta/demo/exception/"
cp "$KIT/mutation/MessageTest.java" "$RUN/src/test/java/com/atleta/demo/exception/"
cp "$KIT/mutation/test.sh" "$RUN/"
printf 'CR-CODE-01 disposable checkout\n' > "$RUN/.cr-code-disposable"
bash "$KIT/scripts/fetch-fixture-jars.sh"
export CR_ECJ="$KIT/jars/ecj.jar" CR_JACOCO_AGENT="$KIT/jars/jacoco-agent.jar" CR_JACOCO_CLI="$KIT/jars/jacoco-cli.jar"
export HOME="$RUN/home"
"$KIT/.venv/bin/python" "$KIT/quality_gate.py" --root "$RUN" --source-root src/main/java --adapter test.sh --timeout 100 --output "${1:?output path required}"
