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

smoke_test() {
  local port="$1"
  local label="$2"
  local base="http://127.0.0.1:${port}/api/v1/tasks"
  local id
  id=$(curl -sf -X POST -H "Content-Type: application/json" \
    -d '{"title":"Smoke test","description":"verify CRUD","priority":"HIGH"}' \
    "$base" | python3 -c "import sys,json; print(json.load(sys.stdin)['id'])")
  local get_code
  get_code=$(curl -s -o /dev/null -w "%{http_code}" "$base/$id")
  [ "$get_code" = "200" ] || { echo "SMOKE FAIL GET $label ($get_code)"; exit 1; }
  local ver
  ver=$(curl -sf -X PATCH -H "Content-Type: application/json" \
    -d '{"done":true,"priority":"LOW"}' "$base/$id" | python3 -c "import sys,json; print(json.load(sys.stdin)['version'])")
  [ "$ver" = "1" ] || { echo "SMOKE FAIL PATCH VERSION $label (got $ver)"; exit 1; }
  local del_code
  del_code=$(curl -s -o /dev/null -w "%{http_code}" -X DELETE "$base/$id")
  [ "$del_code" = "204" ] || { echo "SMOKE FAIL DELETE $label ($del_code)"; exit 1; }
  local nf_code
  nf_code=$(curl -s -o /dev/null -w "%{http_code}" "$base/$id")
  [ "$nf_code" = "404" ] || { echo "SMOKE FAIL 404 $label ($nf_code)"; exit 1; }
  echo "SMOKE OK: $label (POST->GET->PATCH v1->DELETE->404)"
}

bench_variant() {
  local label="$1"
  local jar="$2"
  local port="$3"
  shift 3
  local extra_args=("$@")

  echo "=========================================="
  echo "MATRIX: $label (port $port)"
  echo "=========================================="
  reset_db

  local log="$SCRATCH/matrix_${label}.log"
  local out="$SCRATCH/matrix_${label}.json"

  local t0 t1 start_ms
  t0=$(date +%s%3N)
  "$JAVA_BIN" -Xms128m -Xmx512m "${extra_args[@]}" -jar "$jar" > "$log" 2>&1 &
  local pid=$!
  trap "kill $pid 2>/dev/null || true" RETURN

  for i in $(seq 1 150); do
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
  local idle_mb
  idle_mb=$(( $(ps -o rss= -p "$pid" | tr -d ' ') / 1024 ))
  echo "Cold start: ${start_ms} ms | Idle RSS: ${idle_mb} MB"
  grep -E "started in " "$log" || true

  smoke_test "$port" "$label"

  "$SCRATCH/bench_matrix" -base "http://127.0.0.1:${port}" > "$out"

  local load_mb
  load_mb=$(( $(ps -o rss= -p "$pid" | tr -d ' ') / 1024 ))
  echo "META_${label}: start_ms=${start_ms} idle_mb=${idle_mb} load_mb=${load_mb}"
  grep -E "WARN|ERROR|Exception|blocked" "$log" | head -n 5 || true

  kill "$pid" 2>/dev/null || true
  wait "$pid" 2>/dev/null || true
  trap - RETURN
  sleep 2
}

bench_variant "a1_vt_panache_jooq" "/home/desktop/svelte-runes-tailwind/backend/target/quarkus-app/quarkus-run.jar" 8080 "-Dquarkus.flyway.migrate-at-start=false"
bench_variant "a2_vt_jdbc_raw" "/home/desktop/svelte-runes-tailwind/backend-vt-jdbc/target/quarkus-app/quarkus-run.jar" 8082
bench_variant "b1_reactive_pg_par" "/home/desktop/svelte-runes-tailwind/backend-reactive/target/quarkus-app/quarkus-run.jar" 8081 "-Dtasks.search.parallel=true"
bench_variant "b1_reactive_pg_seq" "/home/desktop/svelte-runes-tailwind/backend-reactive/target/quarkus-app/quarkus-run.jar" 8081 "-Dtasks.search.parallel=false"
bench_variant "b2_reactive_panache" "/home/desktop/svelte-runes-tailwind/backend-reactive-panache/target/quarkus-app/quarkus-run.jar" 8083

reset_db
echo "MATRIX COMPLETE"
