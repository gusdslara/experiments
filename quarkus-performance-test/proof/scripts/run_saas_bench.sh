#!/usr/bin/env bash
set -euo pipefail

SCRATCH=/home/desktop/.gemini/antigravity-cli/brain/f0f628a2-332e-4bda-a31d-6752cd849e94/scratch
PSQL="/usr/lib/postgresql/17/bin/psql -h 127.0.0.1 -p 5432 -U tasks -d tasks -v ON_ERROR_STOP=1 -q"
JAVA_BIN="$(bash -ic 'which java')"

reset_db() {
  $PSQL -c "DELETE FROM tasks WHERE id > 50000;"
  $PSQL -c "UPDATE tasks SET version = 0, done = (id % 3 = 0) WHERE id IN (1, 2);"
  $PSQL -c "VACUUM ANALYZE tasks;"
}

bench_saas() {
  local label="$1"
  local jar="$2"
  local port="$3"
  shift 3
  local extra_args=("$@")

  echo "=========================================="
  echo "SAAS BENCH: $label (port $port)"
  echo "=========================================="
  reset_db

  local log="$SCRATCH/${label}_saas.log"
  local json_out="$SCRATCH/${label}_saas.json"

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

  "$SCRATCH/bench_saas" -base "http://127.0.0.1:${port}" > "$json_out"
  local load_rss_kb
  load_rss_kb=$(ps -o rss= -p "$pid" | tr -d ' ')
  echo "Post-SaaS RSS ($label): $((load_rss_kb / 1024)) MB"

  kill "$pid" 2>/dev/null || true
  wait "$pid" 2>/dev/null || true
  trap - RETURN
  sleep 2
}

bench_saas "backend_a_vt" "/home/desktop/svelte-runes-tailwind/backend/target/quarkus-app/quarkus-run.jar" 8080 "-Dquarkus.flyway.migrate-at-start=false"
bench_saas "backend_b_reactive" "/home/desktop/svelte-runes-tailwind/backend-reactive/target/quarkus-app/quarkus-run.jar" 8081

# Measure Backend A startup WITH Flyway migrate-at-start=true (on existing schema? skip modifying data, just log notice)
reset_db
echo "SAAS BENCH ALL DONE"
