#!/bin/bash
# Checks Best of me's sums and rules without a phone. Needs kotlinc on the path.
cd "$(dirname "$0")/.." && kotlinc app/src/main/java/com/sweep/app/analysis/{FaceMath,BestPicker}.kt tests/BestChecks.kt -include-runtime -d /tmp/best.jar && java -jar /tmp/best.jar "$@"
