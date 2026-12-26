#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# Quarkus 2x2 Benchmark Runner for VPS: OpenJDK 25 (JIT) vs GraalVM 25 (AOT)
# Recommended VPS: 8-16 GiB RAM, 4-8 vCPUs, PostgreSQL 17 with 50,000 rows.
# ==============================================================================

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_BACKENDS_DIR="${REPO_BACKENDS_DIR:-$(cd "$SCRIPT_DIR/../../apps" && pwd)}"
BENCH_BIN="${BENCH_BIN:?Set BENCH_BIN to compiled bench_matrix binary}"
JDK_HOME="${JDK_HOME:-$HOME/.sdkman/candidates/java/25.0.5.1+2-tem}"
GRAAL_HOME="${GRAAL_HOME:-$HOME/.sdkman/candidates/java/25.0.5.1-graal}"
NATIVE_XMX="${NATIVE_XMX:-4g}"
NATIVE_PARALLELISM="${NATIVE_PARALLELISM:-2}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-5432}"
DB_NAME="${DB_NAME:-tasks}"
DB_USER="${DB_USER:-tasks}"
DB_PASSWORD="${DB_PASSWORD:-tasks}"
OUT_DIR="${OUT_DIR:-$PWD/vps_results}"

mkdir -p "$OUT_DIR"
SUMMARY_CSV="$OUT_DIR/summary.csv"
echo "variant,runtime,build_sec,size_mb,start_ms,idle_rss_mb,load_rss_mb,smoke" > "$SUMMARY_CSV"

reset_db() {
  PGPASSWORD="$DB_PASSWORD" psql -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" -v ON_ERROR_STOP=1 -q \
    -c "DELETE FROM tasks WHERE id > 50000;"
  PGPASSWORD="$DB_PASSWORD" psql -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" -v ON_ERROR_STOP=1 -q \
    -c "UPDATE tasks SET version = 0, done = (id % 3 = 0) WHERE id IN (1, 2);"
  PGPASSWORD="$DB_PASSWORD" psql -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" -v ON_ERROR_STOP=1 -q \
    -c "VACUUM ANALYZE tasks;"
}

smoke_test() {
  local port="$1"
  local base="http://127.0.0.1:${port}/api/v1/tasks"
  local id get_code ver del_code nf_body nf_code
  id=$(curl -sf -X POST -H "Content-Type: application/json" \
    -d '{"title":"Smoke test","description":"verify CRUD","priority":"HIGH"}' \
    "$base" | python3 -c "import sys,json; print(json.load(sys.stdin)['id'])")
  get_code=$(curl -s -o /dev/null -w "%{http_code}" "$base/$id")
  [ "$get_code" = "200" ]
  ver=$(curl -sf -X PATCH -H "Content-Type: application/json" \
    -d '{"done":true,"priority":"LOW"}' "$base/$id" | python3 -c "import sys,json; print(json.load(sys.stdin)['version'])")
  [ "$ver" = "1" ]
  del_code=$(curl -s -o /dev/null -w "%{http_code}" -X DELETE "$base/$id")
  [ "$del_code" = "204" ]
  nf_body=$(curl -s -w "\n%{http_code}" "$base/$id")
  nf_code=$(echo "$nf_body" | tail -n1)
  [ "$nf_code" = "404" ]
  # Verify ProblemResponse JSON serialized cleanly (important in GraalVM Native!)
  echo "$nf_body" | head -n -1 | grep -q "Task Not Found"
}

run_and_bench() {
  local label="$1"
  local runtime="$2"
  local build_sec="$3"
  local size_mb="$4"
  local port="$5"
  shift 5

  echo "=========================================="
  echo "RUN: $label [$runtime] (port $port)"
  echo "=========================================="
  reset_db

  local log="$OUT_DIR/${label}_${runtime}.log"
  local json="$OUT_DIR/${label}_${runtime}.json"

  local t0 t1 start_ms idle_mb load_mb smoke="FAIL"
  t0=$(date +%s%3N)
  "$@" > "$log" 2>&1 &
  local pid=$!
  trap "kill $pid 2>/dev/null || true" RETURN

  for _ in $(seq 1 200); do
    if curl -sf "http://127.0.0.1:${port}/q/health/ready" >/dev/null 2>&1; then
      break
    fi
    if ! kill -0 "$pid" 2>/dev/null; then
      echo "ERROR: $label [$runtime] exited early! Check $log"
      tail -n 30 "$log"
      return 1
    fi
    sleep 0.05
  done
  t1=$(date +%s%3N)
  start_ms=$((t1 - t0))
  idle_mb=$(( $(ps -o rss= -p "$pid" | tr -d ' ') / 1024 ))

  if smoke_test "$port"; then
    smoke="OK"
  fi
  echo "Start: ${start_ms} ms | Idle RSS: ${idle_mb} MB | Smoke: $smoke"
  grep -E "started in " "$log" || true

  "$BENCH_BIN" -base "http://127.0.0.1:${port}" > "$json"
  load_mb=$(( $(ps -o rss= -p "$pid" | tr -d ' ') / 1024 ))
  echo "Post-load RSS: ${load_mb} MB"
  echo "${label},${runtime},${build_sec},${size_mb},${start_ms},${idle_mb},${load_mb},${smoke}" >> "$SUMMARY_CSV"

  kill "$pid" 2>/dev/null || true
  wait "$pid" 2>/dev/null || true
  trap - RETURN
  sleep 2
}

build_jdk() {
  local dir="$1"
  local t0 t1
  t0=$(date +%s)
  (cd "$dir" && JAVA_HOME="$JDK_HOME" PATH="$JDK_HOME/bin:$PATH" ./mvnw -B package -DskipTests >/dev/null)
  t1=$(date +%s)
  echo "$((t1 - t0))"
}

build_native() {
  local dir="$1"
  local t0 t1
  t0=$(date +%s)
  (cd "$dir" && JAVA_HOME="$GRAAL_HOME" PATH="$GRAAL_HOME/bin:$PATH" \
    ./mvnw -B package -Pnative -DskipTests -DskipITs \
    -Dquarkus.package.jar.enabled=true \
    -Dquarkus.native.native-image-xmx="$NATIVE_XMX" \
    -Dquarkus.native.additional-build-args="--parallelism=${NATIVE_PARALLELISM}" >/dev/null)
  t1=$(date +%s)
  echo "$((t1 - t0))"
}

measure_variant() {
  local label="$1"
  local folder="$2"
  local port="$3"
  local extra_flag="${4:-}"
  local dir="$REPO_BACKENDS_DIR/$folder"
  local jar="$dir/target/quarkus-app/quarkus-run.jar"
  local bsec jsize nsize runner

  echo ">>> Building JDK: $label"
  bsec=$(build_jdk "$dir")
  jsize=$(du -sm "$dir/target/quarkus-app" | awk '{print $1}')
  if [ -n "$extra_flag" ]; then
    run_and_bench "$label" "jdk25" "$bsec" "$jsize" "$port" \
      "$JDK_HOME/bin/java" -Xms128m -Xmx512m "$extra_flag" -jar "$jar"
  else
    run_and_bench "$label" "jdk25" "$bsec" "$jsize" "$port" \
      "$JDK_HOME/bin/java" -Xms128m -Xmx512m -jar "$jar"
  fi

  echo ">>> Building GraalVM Native: $label"
  if bsec=$(build_native "$dir"); then
    runner=$(ls "$dir"/target/*-runner | head -n1)
    nsize=$(du -sm "$runner" | awk '{print $1}')
    if [ -n "$extra_flag" ]; then
      run_and_bench "$label" "graalvm25-native" "$bsec" "$nsize" "$port" "$runner" "$extra_flag"
    else
      run_and_bench "$label" "graalvm25-native" "$bsec" "$nsize" "$port" "$runner"
    fi
  else
    echo "NATIVE BUILD FAILED for $label — recording failure and continuing."
    echo "${label},graalvm25-native,FAIL,0,0,0,0,BUILD_FAIL" >> "$SUMMARY_CSV"
  fi
}

measure_variant "a1_vt_panache_jooq" "backend" 8080 "-Dquarkus.flyway.migrate-at-start=false"
measure_variant "a2_vt_jdbc_raw" "backend-vt-jdbc" 8082
measure_variant "b1_reactive_pg_par" "backend-reactive" 8081 "-Dtasks.search.parallel=true"
measure_variant "b1_reactive_pg_seq" "backend-reactive" 8081 "-Dtasks.search.parallel=false"
measure_variant "b2_reactive_panache" "backend-reactive-panache" 8083

echo "DONE! Summary:"
cat "$SUMMARY_CSV"
