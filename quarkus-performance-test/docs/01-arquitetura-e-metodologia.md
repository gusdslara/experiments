# 01 — Arquitetura, Paridade e Metodologia

Este documento reúne os **detalhes técnicos** do ambiente de teste para quem quiser validar ou reproduzir o experimento sem poluir a apresentação principal ([`../README.md`](../README.md)).

---

## 1. Ambiente de Execução

| Item | Especificação |
| :--- | :--- |
| **CPU / Memória** | 8 vCPUs, 3,5 GiB RAM (um processo Quarkus por vez, sem disputa) |
| **Runtime JVM** | Java 25 LTS (`-Xms128m -Xmx512m` em todas as variantes) |
| **Framework** | Quarkus `3.40.2.1` |
| **Banco de dados** | PostgreSQL `17.12` local (`127.0.0.1:5432`, `shared_buffers=128MB`, `work_mem=4MB`, `synchronous_commit=off`, `max_connections=100`) |
| **Volume de dados** | **50.000 linhas** na tabela `tasks`, resetadas com `DELETE FROM tasks WHERE id > 50000` + `VACUUM ANALYZE tasks` antes de cada rodada |
| **Geradores de carga** | Binários Go compilados (`proof/scripts/bench*.go`), `MaxIdleConnsPerHost=512`, warmup antes de cada cenário |

---

## 2. Paridade entre as 5 Configurações

Todas as variantes expõem a **mesma API REST**, arquitetura hexagonal (ports & adapters), mesmas validações e mesmos limites:

| Parâmetro | Valor idêntico em todas |
| :--- | :--- |
| Pool máximo de conexões DB | `16` |
| `@Bulkhead` | `64` |
| `@Timeout` | `5s` |
| Cache Caffeine (`tasks-stats`) | `expire-after-write=30S`, `maximum-size=16` |
| Headers HTTP | `ETag` / `If-None-Match` (`304 Not Modified`) em `/api/v1/tasks/stats` |
| Controle de conflito no servidor | `409 Conflict` para versão divergente (`OptimisticLockException` ou `ConcurrentModificationException`) |

### Features Quarkus efetivamente instaladas (extraídas dos logs em `proof/logs/`)

| Variante | Features de persistência / runtime relevantes |
| :--- | :--- |
| **A1** (`tasks-api-vt`) | `agroal`, `flyway` *(desabilitado via `-Dquarkus.flyway.migrate-at-start=false` no benchmark)*, `hibernate-orm`, `hibernate-orm-panache`, `jdbc-postgresql`, `narayana-jta`, `rest`, `rest-jackson`, `cache`, `smallrye-fault-tolerance`, `vertx` *(+ jOOQ `3.21.10`)* |
| **A2** (`tasks-api-vt-jdbc`) | `agroal`, `jdbc-postgresql` *(`transactions=disabled`)*, `narayana-jta` *(puxado transitivamente pelo Agroal, sem `@Transactional`)*, `rest`, `rest-jackson`, `cache`, `smallrye-fault-tolerance`, `vertx` *(zero ORM, zero jOOQ)* |
| **B1-par / B1-seq** (`tasks-api-reactive`) | `reactive-pg-client` *(`pipelining-limit=256`, `cache-prepared-statements=true`)*, `rest`, `rest-jackson`, `cache`, `smallrye-fault-tolerance`, `vertx` *(zero ORM, zero JDBC, zero JTA)* |
| **B2** (`tasks-api-reactive-panache`) | `hibernate-orm`, `hibernate-reactive`, `hibernate-reactive-panache`, `reactive-pg-client`, `rest`, `rest-jackson`, `cache`, `smallrye-fault-tolerance`, `vertx` |

### Ressalvas e observações honestas de log

1. **jOOQ (`A1`):** registrou apenas um `WARN` informativo de versão (`PostgreSQL 17.12` vs matriz testada da versão `3.21.10`). Nenhum erro.
2. **Micrometer (`B1` e `B2`):** registrou um `WARN` inofensivo de gauge duplicado (`postgresql.queue.size` já registrado). Nenhum erro.
3. **Configuração removida no `B1`:** na Bateria 1/2, o Quarkus 3.40.2.1 avisou que duas chaves não existiam no nível raiz (`quarkus.datasource.reactive.max-wait-queue-size` e `prepared-statement-cache-max-size`) e foram ignoradas; foram removidas antes da Matriz 2×2.
4. **Erros/timeouts/leaks:** **zero** em todas as baterias e variantes.

---

## 3. Esquema, Índices e Planos Reais (`EXPLAIN ANALYZE`)

Índices presentes na tabela `tasks` (50.000 linhas):
- `PRIMARY KEY (id)`
- `idx_tasks_done_priority (done, priority)`
- `idx_tasks_created_at (created_at DESC)`
- `idx_tasks_created_id (created_at DESC, id DESC)` *(para paginação keyset O(1))*
- `idx_tasks_title_trgm` — GIN (`LOWER(title) gin_trgm_ops`)
- `idx_tasks_desc_trgm` — GIN (`LOWER(COALESCE(description, '')) gin_trgm_ops`)

Resultados reais obtidos com `EXPLAIN (ANALYZE, BUFFERS)`:

| Query testada | Estratégia escolhida pelo Postgres 17 | Buffers | Tempo de execução |
| :--- | :--- | :---: | :---: |
| Busca seletiva `LIKE '%4200%'` (`LIMIT 21`) | `BitmapOr` usando **GIN `pg_trgm`** (`title` + `description`) → `Bitmap Heap Scan` → `Sort` (15 linhas) | `shared hit=10 read=12` | **`5,874 ms`** *(planning: `11,006 ms`)* |
| Paginação funda `ORDER BY created_at DESC, id DESC LIMIT 20 OFFSET 20000` | `Index Scan` em `idx_tasks_created_id` lendo e descartando **20.020 linhas** | `shared hit=3 read=582` | **`222,386 ms`** *(planning: `1,941 ms`)* |

---

## 4. Smoke Test Obrigatório (Matriz 2×2)

Antes de cada uma das 5 execuções da Matriz 2×2, `proof/scripts/run_matrix.sh` validou o ciclo completo:
1. `POST /api/v1/tasks` → `201 Created` (captura `id`)
2. `GET /api/v1/tasks/{id}` → `200 OK`
3. `PATCH /api/v1/tasks/{id}` → `200 OK` **e `version == 1`** *(confirma incremento imediato / `flush()` no ORM e `RETURNING *` no SQL puro)*
4. `DELETE /api/v1/tasks/{id}` → `204 No Content`
5. `GET /api/v1/tasks/{id}` → `404 Not Found`

Todas as 5 configurações passaram: `SMOKE OK`.
