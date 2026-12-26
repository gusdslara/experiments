# Provas e Reprodutibilidade (`proof/`)

Esta pasta contém **exclusivamente evidências brutas e scripts de execução**, separados da apresentação principal ([`../README.md`](../README.md)) e da documentação técnica ([`../docs/`](../docs/)).

## Inventário

### `scripts/` — Geradores de carga e runners (7 arquivos)
| Arquivo | Função |
| :--- | :--- |
| `bench.go` | Gerador HTTP Go da **Bateria 1** (isolados + sobrecarga `c=96`) |
| `bench_saas.go` | Gerador HTTP Go da **Bateria 2** (cenários SaaS 50k, `hot-row-race`, Alice & Bob) |
| `bench_matrix.go` | Gerador HTTP Go da **Matriz 2×2** (`A1`, `A2`, `B1-par`, `B1-seq`, `B2`) |
| `run_bench.sh` | Runner da Bateria 1 (reset DB, startup, RSS, Go bench) |
| `run_saas_bench.sh` | Runner da Bateria 2 (SaaS) |
| `run_matrix.sh` | Runner da Matriz 2×2 (inclui smoke test `POST → GET → PATCH v1 → DELETE → 404`) |
| `run_graalvm_vs_jdk_vps.sh` | **Runner pronto para VPS** (OpenJDK 25 Just-in-Time vs Oracle GraalVM 25 Native Image nas 5 configs) |

### `results/` — Saídas JSON brutas (9 arquivos)
- **Matriz 2×2:** `matrix_a1_vt_panache_jooq.json`, `matrix_a2_vt_jdbc_raw.json`, `matrix_b1_reactive_pg_par.json`, `matrix_b1_reactive_pg_seq.json`, `matrix_b2_reactive_panache.json`
- **Bateria 1 (isolada + overload):** `backend_a_vt.json`, `backend_b_reactive.json`
- **Bateria 2 (SaaS):** `backend_a_vt_saas.json`, `backend_b_reactive_saas.json`

### `logs/` — Logs brutos do Quarkus (9 arquivos)
Comprovam tempos internos de startup (`started in X.XXXs`), features exatas instaladas, ausência de erros/timeouts/leaks e os únicos warnings informativos (`jOOQ` version mismatch e `Micrometer` gauge duplicado).

- **Matriz 2×2:** `matrix_*.log`
- **Baterias 1 e 2:** `backend_*.log`
