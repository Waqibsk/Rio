#!/usr/bin/env bash
# Build the JMH metadata and classpath, then hand all arguments to JMH.
# Examples:
#   ./run-benchmarks.sh 'FrameCodecBenchmark' -wi 1 -i 2 -r 200ms -w 200ms
#   ./run-benchmarks.sh 'BurstReconnectBenchmark' -wi 1 -i 2 -r 300ms -w 200ms
set -euo pipefail

mvn -q -DskipTests package
exec java -cp "target/classes:target/benchmark-deps/*" org.openjdk.jmh.Main "$@"
