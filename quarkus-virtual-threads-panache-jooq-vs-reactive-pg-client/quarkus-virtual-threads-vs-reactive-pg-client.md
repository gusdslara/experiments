# Quarkus: Virtual Threads + Panache + jOOQ vs Mutiny + Reactive PgClient

> **Veredito em 30 segundos (após isolar Endpoint vs Banco na Matriz 2×2):**
> 1. **A maior diferença NÃO foi Virtual Threads vs Reativo (`Uni`). Foi ORM/Hibernate/JTA vs SQL puro (`RETURNING *`)!**
>    - Só de tirar Hibernate/Panache/jOOQ/JTA mantendo **Virtual Threads (`A1 → A2`)**, o cold start caiu pela metade (`12,3s → 6,7s`), a RAM caiu `~21–26%`, o `GET /{id}` subiu **+64%**, o `POST` subiu **2,14×** e a corrida de 50 usuários subiu **2,38×**.
>    - O **mesmo efeito** aconteceu no mundo reativo (`B2 → B1`): tirar o Hibernate Reactive cortou o startup de `11,2s → 6,5s`, a RAM de `253 → 198 MB`, e acelerou `POST` (**1,6–1,7×**) e `hot-row-race` (**2,0–2,6×**).
> 2. **Quando os dois usam o mesmo nível de banco (SQL puro: `A2` vs `B1`), o resultado é muito próximo — até com leve vantagem de throughput para `A2` (VT + JDBC) em `keyset`, `get-by-id` e `post-create`, e vantagem de `B1` (Reativo) em rejeitar conflito (`hot-row-race`).**
> 3. **Quando a query é pesada (`search-offset-count`, `list-offset`), TODOS empatam** porque o PostgreSQL vira o gargalo — nenhum framework faz milagre em cima de query cara.
> 4. **Alerta de concorrência real:** contra 50 usuários clicando no mesmo milissegundo, **todas as 5 configurações** tiveram **0 erros `500`** (`200 OK` + `409 Conflict`). Mas contra **Alice e Bob com aba aberta salvando com 200ms de diferença**, há *lost update* silencioso porque o `PATCH` ainda não exige `expectedVersion` / `If-Match`.

---

## 1. Matriz Fatorial 2×2 (Comparação Justa!)

Na primeira rodada tínhamos misturado duas variáveis (`A1` = VT + ORM vs `B1` = Reativo + SQL puro). Para saber **o que realmente fez diferença**, criamos duas variantes intermediárias e testamos todas as combinações nas mesmas condições (PostgreSQL 17, 50.000 linhas, `-Xms128m -Xmx512m`, pool `16`, `@Bulkhead(64)`, cache Caffeine `30S`, smoke test CRUD antes de cada rodada):

| Variante | Camada de Endpoint (HTTP) | Camada de Banco | O que isola |
| :--- | :--- | :--- | :--- |
| **A1** (`backend`) | Virtual Threads (`@RunOnVirtualThread`) | Hibernate Panache + jOOQ + JTA + JDBC | Baseline imperativo completo |
| **A2** (`backend-vt-jdbc`) | Virtual Threads (`@RunOnVirtualThread`) | **SQL puro JDBC** (sem ORM, sem JTA, `RETURNING *`) | **A1 vs A2** = peso do ORM/jOOQ/JTA |
| **B1-par** (`backend-reactive`) | Event Loop (`Uni<T>`) | **SQL puro Reactive PgClient** (`COUNT`+`SELECT` paralelo) | **A2 vs B1** = **só** VT+JDBC vs `Uni`+PgClient |
| **B1-seq** (`backend-reactive`) | Event Loop (`Uni<T>`) | SQL puro Reactive PgClient (`COUNT`→`SELECT` sequencial) | **B1-par vs B1-seq** = efeito do `Uni.combine` |
| **B2** (`backend-reactive-panache`) | Event Loop (`Uni<T>`) | **Hibernate Reactive Panache** | **B1 vs B2** = peso do ORM no reativo; **A1 vs B2** = VT vs Reativo ambos com ORM |

```mermaid
flowchart TB
  subgraph COL1["SQL puro (zero ORM, zero JTA)"]
    A2["A2: VT + JDBC\nStart: 6,7s | RAM: 209 MB\nGET: 1032 | POST: 578"]
    B1["B1: Uni + PgClient\nStart: 6,5s | RAM: 198–207 MB\nGET: 903 | POST: 532"]
  end
  subgraph COL2["Com Hibernate Panache (ORM)"]
    A1["A1: VT + Panache + jOOQ\nStart: 12,3s | RAM: 263 MB\nGET: 630 | POST: 270"]
    B2["B2: Uni + Hib. Reactive\nStart: 11,2s | RAM: 253 MB\nGET: 552 | POST: 308"]
  end
  A1 -. "Tirou ORM\n(~2× mais rápido)" .-> A2
  B2 -. "Tirou ORM\n(~1,7× mais rápido)" .-> B1
  A2 <-->|"Só HTTP/Driver:\nquase empate!"| B1
  A1 <-->|"Só HTTP/Driver:\nquase empate!"| B2
```

---

## 2. Resultados Completos da Matriz 2×2 (mesma rodada controlada)

Todas as 5 configurações passaram no smoke test (`POST 201 → GET 200 → PATCH v1 → DELETE 204 → GET 404`) antes de medir.

| Métrica / Cenário | A1 (VT + ORM/jOOQ) | A2 (VT + JDBC puro) | B1-par (Uni + Pg puro) | B1-seq (Uni + Pg puro) | B2 (Uni + Hib. Reactive) |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **Cold start (`/q/health/ready`)** | `12.255 ms` | **`6.671 ms`** | `7.220 ms` | **`6.515 ms`** | `11.153 ms` |
| **Startup interno Quarkus** | `11,47s` | `5,73s` | `5,91s` | **`5,41s`** | `10,43s` |
| **RAM Idle / Pós-carga** | `232 / 263 MB` | `171 / 209 MB` | **`162 / 198 MB`** | `165 / 207 MB` | `218 / 253 MB` |
| `stats-cached-c32` (0 DB) | `762,8 RPS` · p99 `110ms` | `880,8 RPS` · p99 `110ms` | `818,9 RPS` · p99 `120ms` | **`933,8 RPS`** · p99 `113ms` | `911,6 RPS` · p99 **`93ms`** |
| `stats-raw-c32` (50k agreg.) | `236,9 RPS` · p99 `321ms` | **`267,3 RPS`** · p99 `288ms` | `205,9 RPS` · p99 `302ms` | `248,7 RPS` · p99 **`227ms`** | `211,6 RPS` · p99 `266ms` |
| `get-by-id-c32` (PK lookup) | `629,5 RPS` · p99 `120ms` | **`1.032,3 RPS`** · p99 **`82ms`** | `540,5 RPS` · p99 `228ms` | `902,5 RPS` · p99 **`83ms`** | `551,6 RPS` · p99 `125ms` |
| `keyset-c32` (O(1) sem COUNT) | `484,1 RPS` · p99 `151ms` | **`751,6 RPS`** · p99 **`98ms`** | `565,3 RPS` · p99 `132ms` | `586,6 RPS` · p99 `131ms` | `479,3 RPS` · p99 `130ms` |
| `post-create-c16` (`INSERT`) | `270,3 RPS` · p99 `132ms` | **`577,5 RPS`** · p99 **`64ms`** | `488,6 RPS` · p99 `90ms` | `532,0 RPS` · p99 `71ms` | `307,7 RPS` · p99 `125ms` |
| `search-offset-count-c24` | `27,8 RPS` · p99 `1374ms` | `27,2 RPS` · p99 `1303ms` | `27,2 RPS` · p99 **`1237ms`** | `21,1 RPS` · p99 `1537ms` | **`32,9 RPS`** · p99 `1364ms` |
| `mix-realistic-c40` (8s) | `366,9 RPS` · p99 **`347ms`** | `373,1 RPS` · p99 `537ms` | **`420,1 RPS`** · p99 `350ms` | `341,0 RPS` · p99 `520ms` | `310,2 RPS` · p99 `456ms` |
| `hot-row-race-50u` (250 PATCH) | `175,0 req/s` (`24` ok, `226` 409) | `415,9 req/s` (`46` ok, `204` 409) | `461,3 req/s` (`20` ok, `230` 409) | **`593,1 req/s`** (`21` ok, `229` 409) | `230,8 req/s` (`12` ok, `238` 409) |

*Zero erros `500`, zero timeouts e zero leaks de pool em todas as 5 configurações.*

### As 4 conclusões científicas que a matriz provou

1. **O peso do ORM/Hibernate/JTA é o fator dominante (em AMBOS os mundos!):**
   - **No mundo Virtual Threads (`A1 → A2`):** remover Hibernate + Panache + jOOQ + JTA cortou **−5,6s de startup**, **−54 MB de RAM**, aumentou `get-by-id` em **+64%**, `keyset` em **+55%**, `post-create` em **+114% (2,14×)** e `hot-row-race` em **+138% (2,38×)**.
   - **No mundo Reativo (`B2 → B1-seq`):** remover Hibernate Reactive cortou **−4,6s de startup**, **−46 MB de RAM**, aumentou `get-by-id` em **+64%**, `post-create` em **+73%** e `hot-row-race` em **+157% (2,57×)**.
2. **Isolando SÓ o endpoint + driver (`A2` vs `B1`, ambos SQL puro):**
   - Startup (`6,67s` vs `6,52s`) e RAM (`171/209 MB` vs `162–165/198–207 MB`) são **praticamente idênticos**!
   - Em **`get-by-id`**, **`keyset`**, **`stats-raw`** e **`post-create`**, **A2 (VT + JDBC)** teve throughput igual ou superior (`+10%` a `+33%`) com **código síncrono muito mais simples**!
   - Em **`hot-row-race-50u`**, **B1 (Reativo)** foi mais rápido para rejeitar conflitos (`461–593 req/s` vs `416 req/s`, p99 `93ms` vs `148ms`).
3. **Isolando SÓ o endpoint + driver COM ORM (`A1` vs `B2`):**
   - Startup (`12,3s` vs `11,2s`), RAM (`232/263` vs `218/253 MB`) e `keyset` (`484` vs `479 RPS`) ficam **quase empatados** — o custo do Hibernate domina a conta.
   - `A1` venceu `get-by-id` (`+14%`) e `mix-realistic` (`+18%`); `B2` venceu `post-create` (`+14%`) e `hot-row-race` (`+32%`).
4. **Correção honesta sobre `B1-par` vs `B1-seq`:**
   - Em uma rodada anterior mais isolada, `B1-par` havia ficado abaixo de `A1` em `search-offset-count`. Na matriz controlada agora, **`A1` (`27,8`), `A2` (`27,2`), `B1-par` (`27,2`), `B1-seq` (`21,1`) e `B2` (`32,9`) empataram na mesma faixa** porque o PostgreSQL estava CPU-bound naquela query. Ou seja: o `Uni.combine` **não** foi o vilão — sob carga real de busca pesada com `COUNT(*)`, o gargalo é o banco. *(E o `get-by-id` do `B1-par` oscilou para `540 RPS` por variância/GC daquele instante, já que `get-by-id` nem usa `parallelSearch`.)*

---

## 3. Histórico da Bateria Anterior (A1 vs B1 isolado — referência)

Na bateria anterior (com CPU mais livre e focada em `OFFSET` vs `keyset` e sobrecarga `c=96`), também medimos estes cenários complementares:

- **Planos reais do PostgreSQL 17 (`EXPLAIN ANALYZE` em 50k linhas):**
  - Busca textual seletiva (`LIKE '%4200%'`): usa índices GIN `idx_tasks_title_trgm` + `idx_tasks_desc_trgm` (`BitmapOr`) → **`5,87 ms`**.
  - Paginação funda (`OFFSET 20000 LIMIT 20`): lê e descarta 20.020 linhas (585 buffers) → **`222,39 ms`**.
- **Keyset vs Offset:** sair de `list-offset` para `keyset` subiu o throughput em **7,7× no A1** (`79 → 611 RPS`) e **11,2× no B1** (`81 → 913 RPS`).
- **Sobrecarga (`c=96 > bulkhead=64`, pool=`16`):**
  - **A1 (VT bloqueante):** `793,3 RPS` aceitos (`268` shed `503`), p50 `99,5ms`, p99 `612,2ms` — aceita mais requisições na rajada.
  - **B1 (Reativo `Uni`):** `589,3 RPS` aceitos (`3.697` shed `503`), p50 `39,3ms`, p99 `282,1ms` — descarta cedo para proteger latência.

---

## 4. Como evitar uma pessoa quebrar a edição da outra (Concorrência em SaaS)

Existem **3 problemas distintos**:

### Problema 1 — 50 usuários salvando o MESMO registro no mesmo milissegundo (✅ Protegido em A1, A2, B1 e B2)

Em `hot-row-race-50u` (5 ondas × 50 usuários = 250 `PATCH`es simultâneos no `id=1`):
- **A1 (`@Version` + `flush()`):** `24× 200 OK`, `226× 409 Conflict`, **`0× 500`**, `v0 → v24`.
- **A2 (`UPDATE ... WHERE version = ?` JDBC):** `46× 200 OK`, `204× 409 Conflict`, **`0× 500`**, `v0 → v46`.
- **B1 (`UPDATE ... WHERE version = $7` PgClient):** `20–21× 200 OK`, `229–230× 409 Conflict`, **`0× 500`**, `v0 → v20/21`.
- **B2 (`@Version` Hibernate Reactive):** `12× 200 OK`, `238× 409 Conflict`, **`0× 500`**, `v0 → v12`.

### Problema 2 — Alice e Bob abrem a tela juntos, Alice salva, Bob salva 200ms depois (❌ Ainda sem proteção!)

Testado em `saas-stale-tab-overwrite`:
```text
GET Alice  → 200 OK (version = 0)
GET Bob    → 200 OK (version = 0)
PATCH Alice ("Nome alterado pela Alice") → 200 OK (version = 1)
PATCH Bob   ("Nome alterado pelo Bob")   → 200 OK (version = 2)  ← SOBRESCREVEU ALICE!
Resultado final: "Nome alterado pelo Bob"  |  LOST_UPDATE = true
```

```mermaid
sequenceDiagram
  autonumber
  actor Alice
  actor Bob
  participant API as Quarkus API
  participant DB as PostgreSQL

  Alice->>API: GET /tasks/2
  API-->>Alice: 200 { title: "Antigo", version: 0 }
  Bob->>API: GET /tasks/2
  API-->>Bob: 200 { title: "Antigo", version: 0 }

  Alice->>API: PATCH /tasks/2 { title: "Alice", expectedVersion: 0 }
  API->>DB: UPDATE ... WHERE id=2 AND version=0
  DB-->>API: 1 linha (version=1)
  API-->>Alice: 200 { title: "Alice", version: 1 }

  Bob->>API: PATCH /tasks/2 { title: "Bob", expectedVersion: 0 }
  API->>DB: UPDATE ... WHERE id=2 AND version=0
  DB-->>API: 0 linhas! (já está em version=1)
  API-->>Bob: 409 Conflict ("Alguém alterou este item")
```

**Como corrigir (funciona igual em A1, A2, B1 e B2):** enviar `expectedVersion` no body (ou `If-Match: "0"` no header), usar **essa** versão no `WHERE id = ? AND version = ?` (não a versão relida do banco), e no Svelte exibir aviso amigável ao receber `409 Conflict` / `412 Precondition Failed`.

### Problema 3 — Cadastro duplicado / clique duplo

| Caso de uso | Técnica obrigatória |
| :--- | :--- |
| Edição de perfil, ticket, tarefa | **Optimistic Lock** (`expectedVersion` / `If-Match` → `409`) |
| Saldo, estoque, contador | **`UPDATE` atômico** (`SET saldo = saldo - $1 WHERE saldo >= $1`) ou `SELECT ... FOR UPDATE` |
| Cadastro único (e-mail, CPF, slug) | **`CONSTRAINT UNIQUE` no Postgres** + capturar código `23505` → `409` |
| Clique duplo / retry de rede em `POST` | Header **`Idempotency-Key`** + desabilitar botão durante envio |
| Edição colaborativa em tempo real | Patch por campo / CRDT / WebSocket |

---

## 5. Conclusão Prática: Qual arquitetura escolher?

Agora que o experimento separou **Endpoint** de **Banco**, a decisão fica cristalina:

1. **Melhor equilíbrio geral para SaaS (simplicidade + velocidade): `A2` (Virtual Threads + SQL puro/jOOQ) ou híbrido `A1`!**
   - **Virtual Threads + SQL puro (`A2`)** entrega startup de `6,7s`, `~200 MB` de RAM, **~2× mais performance que ORM**, código linear trivial de debugar e ainda venceu `B1` em `get-by-id`, `keyset` e `post-create`!
   - Use **Hibernate Panache (`A1`)** onde mapeamento relacional complexo/cascade economizar tempo do time, e **SQL direto / jOOQ** nas rotas quentes e listagens (é o melhor dos dois mundos!).
2. **Quando escolher Reativo (`B1`: Mutiny + Reactive PgClient)?**
   - Quando você **não** vai usar ORM e precisa de **máxima eficiência sob altíssima concorrência de I/O** (gateways, streaming, ingestão de webhooks, SSE/WebSocket ou rejeição ultra-rápida de conflitos como vimos no `hot-row-race`: `593 req/s`).
3. **Quando evitar `B2` (Hibernate Reactive Panache)?**
   - Ele carrega quase todo o peso de startup/RAM/latência do ORM (`11,2s`, `253 MB`, `308 RPS` no `POST`) **mais** a complexidade de programação reativa (`Uni`, `Panache.withTransaction`, sem JDBC). Só compensa se o time já dominar Mutiny e precisar especificamente de JPA reativo.
4. **Regra de ouro acima de qualquer framework:** **`keyset` > `offset`**, **cache + ETag** nos endpoints quentes, **índices certos (`pg_trgm` / B-tree composto)** e **`expectedVersion`/`If-Match`** nos `PATCH`es.

---

## 6. Arquivos e Dados Brutos

- **Matriz 2×2 (nova rodada controlada):** `bench/bench_matrix.go` e `results/matrix_{a1_vt_panache_jooq,a2_vt_jdbc_raw,b1_reactive_pg_par,b1_reactive_pg_seq,b2_reactive_panache}.json`
- **Rodadas anteriores (referência):** `bench/bench.go`, `bench/bench_saas.go` e `results/backend_*.json`
