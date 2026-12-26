#!/usr/bin/env bash
set -euo pipefail

SCRATCH=/home/desktop/.gemini/antigravity-cli/brain/f0f628a2-332e-4bda-a31d-6752cd849e94/scratch
PSQL="/usr/lib/postgresql/17/bin/psql -h 127.0.0.1 -p 5432 -U tasks -d tasks -v ON_ERROR_STOP=1 -q"
JAVA_BIN="$(bash -ic 'which java')"

bench_one() {
  local label="$1"
  local jar="$2"
  local port="$3"
  shift 3
  local extra_args=("$@")

  echo "=========================================="
  echo "BENCHMARKING: $label (port $port)"
  echo "=========================================="

  # Reset DB to exact 50,000 rows
  $PSQL -c "DELETE FROM tasks WHERE id > 50000;" ; $PSQL -c "VACUUM ANALYZE tasks;"

  local log="$SCRATCH/${label}.log"
  local json_out="$SCRATCH/${label}.json"

  local t0 t1 start_ms
  t0=$(date +%s%3N)
  "$JAVA_BIN" -Xms128m -Xmx512m "${extra_args[@]}" -jar "$jar" > "$log" 2>&1 &
  local pid=$!

  trap "kill $pid 2>/dev/null || true" RETURN

  for i in $(seq 1 120); do
    if curl -sf "http://127.0.0.1:${port}/q/health/ready" >/dev/null 2>&1; then
      break
    fi
    if ! kill -0 "$pid" 2>/dev/null; then
      echo "ERROR: $label exited early!"
      cat "$log"
      exit 1
    fi
    sleep 0.1
  done
  t1=$(date +%s%3N)
  start_ms=$((t1 - t0))
  local idle_rss_kb
  idle_rss_kb=$(ps -o rss= -p "$pid" | tr -d ' ')
  echo "Cold start (to /q/health/ready 200): ${start_ms} ms"
  grep -E "started in " "$log" || true
  echo "Idle RSS: $((idle_rss_kb / 1024)) MB (${idle_rss_kb} KB)"

  # Run Go benchmark
  "$SCRATCH/bench" -base "http://127.0.0.1:${port}" -dur 6 -warm 2 > "$json_out"

  local load_rss_kb
  load_rss_kb=$(ps -o rss= -p "$pid" | tr -d ' ')
  echo "Post-load RSS: $((load_rss_kb / 1024)) MB (${load_rss_kb} KB)"
  echo "META_${label}: start_ms=${start_ms} idle_rss_kb=${idle_rss_kb} load_rss_kb=${load_rss_kb}"

  kill "$pid" 2>/dev/null || true
  wait "$pid" 2>/dev/null || true
  trap - RETURN
  sleep 2
}

bench_one "backend_a_vt" "/home/desktop/svelte-runes-tailwind/backend/target/quarkus-app/quarkus-run.jar" 8080 "-Dquarkus.flyway.migrate-at-start=false"
bench_one "backend_b_reactive" "/home/desktop/svelte-runes-tailwind/backend-reactive/target/quarkus-app/quarkus-run.jar" 8081

# Clean up synthetic rows
$PSQL -c "DELETE FROM tasks WHERE id > 50000;" ; $PSQL -c "VACUUM ANALYZE tasks;"
echo "ALL DONE"
