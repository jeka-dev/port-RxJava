#!/usr/bin/env bash
# Benchmarks the Gradle build against the JeKa build of this repository.
# Usage: bench/benchmark.sh [build-runs] [test-runs]
# Gradle and JeKa runs are interleaved to spread machine noise. Writes bench/results.csv and bench/logs/.
set -u
cd "$(dirname "$0")/.."

BUILD_RUNS=${1:-5}
TEST_RUNS=${2:-3}
OUT=bench/results.csv
LOGS=bench/logs
mkdir -p "$LOGS"
echo "scenario,tool,run,seconds,exit" > "$OUT"

now() { perl -MTime::HiRes=time -e 'printf "%.3f\n", time'; }

# measure <scenario> <tool> <run> <command...>
measure() {
  local scenario=$1 tool=$2 run=$3; shift 3
  local log="$LOGS/$scenario-$tool-$run.log" start end code
  start=$(now)
  "$@" > "$log" 2>&1
  code=$?
  end=$(now)
  local secs
  secs=$(perl -e "printf '%.2f', $end - $start")
  echo "$scenario,$tool,$run,$secs,$code" >> "$OUT"
  printf '%-10s %-6s run %-2s %8ss  exit=%s\n' "$scenario" "$tool" "$run" "$secs" "$code"
}

clean_all() { rm -rf build jeka-output; }

GRADLE_PACK=(./gradlew jar)
JEKA=${JEKA:-jeka}   # jeka.version is unset: use the JeKa on the PATH
JEKA_PACK=("$JEKA" project: pack)
GRADLE_TEST=(./gradlew test testNG)
JEKA_TEST=("$JEKA" ${JEKA_TEST_ARGS:-} project: test)   # JEKA_TEST_ARGS: e.g. -D@project.test.forkCount=4

# Warm-up: starts the Gradle daemon, fills dependency caches, compiles jeka-src.
clean_all; measure warmup gradle 0 "${GRADLE_PACK[@]}"
clean_all; measure warmup jeka 0 "${JEKA_PACK[@]}"

for i in $(seq 1 "$BUILD_RUNS"); do
  clean_all; measure clean-pack gradle "$i" "${GRADLE_PACK[@]}"
  measure no-change gradle "$i" "${GRADLE_PACK[@]}"
  clean_all; measure clean-pack jeka "$i" "${JEKA_PACK[@]}"
  measure no-change jeka "$i" "${JEKA_PACK[@]}"
done

for i in $(seq 1 "$TEST_RUNS"); do
  clean_all; measure test gradle "$i" "${GRADLE_TEST[@]}"
  clean_all; measure test jeka "$i" "${JEKA_TEST[@]}"
done

# Medians
echo
perl -F, -lane '
  next if $. == 1 || $F[0] eq "warmup";
  push @{$t{"$F[0] $F[1]"}}, $F[3];
  END {
    for my $k (sort keys %t) {
      my @v = sort { $a <=> $b } @{$t{$k}};
      my $n = @v; my $m = $n % 2 ? $v[$n/2] : ($v[$n/2-1] + $v[$n/2]) / 2;
      printf "%-20s median %8.2fs  min %8.2fs  max %8.2fs  (n=%d)\n", $k, $m, $v[0], $v[-1], $n;
    }
  }' "$OUT"
