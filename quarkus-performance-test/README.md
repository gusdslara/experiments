# Quarkus Performance Test — Virtual Threads vs Reativo × Hibernate Panache vs SQL Puro

> **Guia de navegação:** esta página é a **apresentação principal** (resumo visual, veredito claro e por quê).
> Os números completos sem corte ficam em **[`docs/`](./docs/)** e todos os scripts, JSONs e logs auditáveis ficam em **[`proof/`](./proof/)**.

| Seção | Conteúdo |
| :--- | :--- |
| **Você está aqui:** `README.md` | Visão geral didática, matriz 2×2, gráficos visuais, SaaS, concorrência e decisão |
| [`docs/01-arquitetura-e-metodologia.md`](./docs/01-arquitetura-e-metodologia.md) | Hardware, PostgreSQL 17, índices, `EXPLAIN ANALYZE`, paridade e features instaladas |
| [`docs/02-matriz-2x2-detalhada.md`](./docs/02-matriz-2x2-detalhada.md) | **Todos** os números da Matriz 2×2 (RPS, avg, p50, p95, p99, max, status codes) + variações |
| [`docs/03-cenarios-saas-e-rodadas-anteriores.md`](./docs/03-cenarios-saas-e-rodadas-anteriores.md) | Baterias 1 e 2 completas (isolada, sobrecarga `c=96`, scroll fundo, busca, carga mista, signup) |
| [`docs/04-concorrencia-e-guia-de-decisao.md`](./docs/04-concorrencia-e-guia-de-decisao.md) | Os 3 problemas de concorrência em SaaS, diagrama Alice & Bob, soluções e checklist |
| [`proof/`](./proof/) | Provas brutas: `scripts/` (6 arquivos), `results/` (9 JSONs), `logs/` (9 logs Quarkus) |

---

## Veredito em 30 segundos

| Pergunta | Resposta direta | Prova numérica principal |
| :--- | :--- | :--- |
| **O que MAIS impactou performance?** | **Camada de banco (ORM/Hibernate vs SQL puro)** — muito mais que o modelo de threads | Tirar o ORM **dobrou o `POST`**, reduziu **startup em ~45%** e **RAM em ~21–26%** nos **dois** mundos |
| **Com o mesmo SQL puro, quem ganhou?** | **A2 (Virtual Threads + JDBC)** na maioria das leituras/escritas; **B1 (Reativo + PgClient)** na rejeição rápida de conflito | `GET /{id}`: **1.032 vs 903 RPS** · `keyset`: **752 vs 587** · `POST`: **578 vs 532** · `hot-row-race`: **B1 593 vs A2 416 req/s** |
| **Com o mesmo ORM (Hibernate Panache)?** | **Empate prático** — o custo do Hibernate domina a conta nos dois | Startup **12,3s vs 11,2s** · RAM **263 vs 253 MB** · `keyset`: **484 vs 479 RPS** |
| **Quando NENHUM framework salva?** | **Query pesada (`OFFSET`, `COUNT` + `CASE` sort, `LIKE` amplo)** | Todos empataram em **~21–33 RPS** em `search-offset-count` (PostgreSQL CPU-bound) |
| **E concorrência no mesmo dado?** | **Mesmo ms:** protegido em **todas** as 5 configs (`0` erros `500`) · **Aba antiga:** quebra nas duas hoje | 50u simultâneos → `409 Conflict` íntegro · Alice & Bob (+200ms) → **`LOST_UPDATE = true`** |

---

## 1. Por que fizemos a Matriz 2×2?

Na primeira rodada tínhamos misturado duas coisas diferentes:
- **A1** usava **Virtual Threads + Hibernate Panache + jOOQ + JTA**
- **B1** usava **Event Loop (`Uni`) + SQL puro (Reactive PgClient)**

Isso não permitia saber o que veio do **endpoint** e o que veio do **banco**. Por isso criamos **A2** e **B2** e testamos **as 4 combinações (+ `B1-seq`)** nas mesmas condições (Quarkus `3.40.2.1`, Java 25, PostgreSQL 17.12, 50.000 linhas, `-Xms128m -Xmx512m`, pool `max-size=16`, `@Bulkhead(64)`, `@Timeout(5s)`, cache Caffeine `30S`):

```mermaid
flowchart TB
  subgraph SQL["Banco: SQL puro (sem ORM, RETURNING *)"]
    A2["A2 — Virtual Threads + JDBC\nStart: 6,7s | RAM: 209 MB\nGET: 1.032 | Keyset: 752 | POST: 578"]
    B1["B1 — Mutiny (Uni) + PgClient\nStart: 6,5s | RAM: 198–207 MB\nGET: 903 | Keyset: 587 | POST: 532"]
  end
  subgraph ORM["Banco: Hibernate Panache (ORM)"]
    A1["A1 — Virtual Threads + Panache + jOOQ\nStart: 12,3s | RAM: 263 MB\nGET: 630 | Keyset: 484 | POST: 270"]
    B2["B2 — Mutiny (Uni) + Hib. Reactive\nStart: 11,2s | RAM: 253 MB\nGET: 552 | Keyset: 479 | POST: 308"]
  end
  A1 -. "Tirou ORM → ~2× mais rápido" .-> A2
  B2 -. "Tirou ORM → ~1,7× mais rápido" .-> B1
  A2 <-->|"Só HTTP/Driver:\nquase empate!"| B1
  A1 <-->|"Só HTTP/Driver:\nquase empate!"| B2
```

> *Detalhe técnico fiel aos logs:* em `A2`, `quarkus.datasource.jdbc.transactions=disabled` desliga transações JTA nas queries (sem `@Transactional`), embora a extensão `narayana-jta` ainda apareça carregada transitivamente pelo Agroal.

---

## 2. Comparativo Visual Rápido (Matriz 2×2 — Mesma Rodada)

*(Barras proporcionais ao melhor resultado de cada métrica; valores completos com `avg`, `p50`, `p95`, `p99` e `max` em [`docs/02-matriz-2x2-detalhada.md`](./docs/02-matriz-2x2-detalhada.md).)*

### Startup (menor é melhor)
```text
B1-seq (Uni + Pg puro)     ███████████░░░░░░░░░  6.515 ms  (interno: 5,41s)  ← menor
A2     (VT  + JDBC puro)   ███████████░░░░░░░░░  6.671 ms  (interno: 5,73s)
B1-par (Uni + Pg puro)     ████████████░░░░░░░░  7.220 ms  (interno: 5,91s)
B2     (Uni + Hib. React.) ██████████████████░░ 11.153 ms  (interno: 10,43s)
A1     (VT  + ORM/jOOQ)    ████████████████████ 12.255 ms  (interno: 11,47s)
```

### Memória RSS pós-carga (menor é melhor)
```text
B1-par (Uni + Pg puro)     ███████████████░░░░░  198 MB  (idle: 162 MB)  ← menor
B1-seq (Uni + Pg puro)     ████████████████░░░░  207 MB  (idle: 165 MB)
A2     (VT  + JDBC puro)   ████████████████░░░░  209 MB  (idle: 171 MB)
B2     (Uni + Hib. React.) ███████████████████░  253 MB  (idle: 218 MB)
A1     (VT  + ORM/jOOQ)    ████████████████████  263 MB  (idle: 232 MB)
```

### Throughput `GET /{id}` — c=32 (maior é melhor)
```text
A2     (VT  + JDBC puro)   ████████████████████ 1.032,3 RPS  (p99:  82 ms)  ← vencedor
B1-seq (Uni + Pg puro)     █████████████████░░░   902,5 RPS  (p99:  83 ms)
A1     (VT  + ORM/jOOQ)    ████████████░░░░░░░░   629,5 RPS  (p99: 120 ms)
B2     (Uni + Hib. React.) ███████████░░░░░░░░░   551,6 RPS  (p99: 125 ms)
B1-par (Uni + Pg puro)*    ██████████░░░░░░░░░░   540,5 RPS  (p99: 228 ms)
```
*\*Oscilação pontual de GC/CPU nesse ponto (veja nota de variância em [`docs/02-matriz-2x2-detalhada.md`](./docs/02-matriz-2x2-detalhada.md)).*

### Throughput `POST` create — c=16 (maior é melhor)
```text
A2     (VT  + JDBC puro)   ████████████████████   577,5 RPS  (p99:  64 ms)  ← vencedor
B1-seq (Uni + Pg puro)     ██████████████████░░   532,0 RPS  (p99:  71 ms)
B1-par (Uni + Pg puro)     █████████████████░░░   488,6 RPS  (p99:  90 ms)
B2     (Uni + Hib. React.) ███████████░░░░░░░░░   307,7 RPS  (p99: 125 ms)
A1     (VT  + ORM/jOOQ)    █████████░░░░░░░░░░░   270,3 RPS  (p99: 132 ms)
```

### Corrida de 50 usuários no mesmo registro — `hot-row-race-50u` (maior é melhor, 0 erros `500`)
```text
B1-seq (Uni + Pg puro)     ████████████████████   593,1 req/s (21 ok / 229 409 / p99:  93 ms)  ← vencedor
B1-par (Uni + Pg puro)     ████████████████░░░░   461,3 req/s (20 ok / 230 409 / p99: 116 ms)
A2     (VT  + JDBC puro)   ██████████████░░░░░░   415,9 req/s (46 ok / 204 409 / p99: 148 ms)
B2     (Uni + Hib. React.) ████████░░░░░░░░░░░░   230,8 req/s (12 ok / 238 409 / p99: 275 ms)
A1     (VT  + ORM/jOOQ)    ██████░░░░░░░░░░░░░░   175,0 req/s (24 ok / 226 409 / p99: 375 ms)
```

---

## 3. Tabela-Resumo da Matriz 2×2

| Cenário | A1 (VT + ORM/jOOQ) | A2 (VT + JDBC) | B1-par (Uni + Pg) | B1-seq (Uni + Pg) | B2 (Uni + Hib. React.) | Melhor |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| Cold start (`/q/health/ready`) | `12.255 ms` | `6.671 ms` | `7.220 ms` | **`6.515 ms`** | `11.153 ms` | **B1-seq / A2** |
| RAM Idle / Pós-carga | `232 / 263 MB` | `171 / 209 MB` | **`162 / 198 MB`** | `165 / 207 MB` | `218 / 253 MB` | **B1-par** |
| `stats-cached-c32` (0 DB) | `762,8 RPS` | `880,8 RPS` | `818,9 RPS` | **`933,8 RPS`** | `911,6 RPS` | **B1-seq** |
| `stats-raw-c32` (50k agreg.) | `236,9 RPS` | **`267,3 RPS`** | `205,9 RPS` | `248,7 RPS` | `211,6 RPS` | **A2** |
| `get-by-id-c32` (PK) | `629,5 RPS` | **`1.032,3 RPS`** | `540,5 RPS` | `902,5 RPS` | `551,6 RPS` | **A2** |
| `keyset-c32` (O(1) sem COUNT) | `484,1 RPS` | **`751,6 RPS`** | `565,3 RPS` | `586,6 RPS` | `479,3 RPS` | **A2** |
| `post-create-c16` (`INSERT`) | `270,3 RPS` | **`577,5 RPS`** | `488,6 RPS` | `532,0 RPS` | `307,7 RPS` | **A2** |
| `search-offset-count-c24` | `27,8 RPS` | `27,2 RPS` | `27,2 RPS` | `21,1 RPS` | **`32,9 RPS`** | **Empate (DB-bound)** |
| `mix-realistic-c40` (8s) | `366,9 RPS` | `373,1 RPS` | **`420,1 RPS`** | `341,0 RPS` | `310,2 RPS` | **B1-par (p99: A1/B1-par)** |
| `hot-row-race-50u` (250 PATCH) | `175,0 req/s` | `415,9 req/s` | `461,3 req/s` | **`593,1 req/s`** | `230,8 req/s` | **B1-seq** |

*Todas as 5 configurações passaram no smoke test (`POST 201 → GET 200 → PATCH v1 → DELETE 204 → GET 404`) com **0 erros `500`** e **0 leaks de pool**.*

---

## 4. Achados de SaaS Real (Baterias 1 e 2)

Os detalhes numéricos completos das baterias anteriores (A1 vs B1) estão em [`docs/03-cenarios-saas-e-rodadas-anteriores.md`](./docs/03-cenarios-saas-e-rodadas-anteriores.md). Os destaques práticos:

- **`keyset` vs `OFFSET` (maior ganho de todo o projeto!):**
  - Sair de `list-offset` para `keyset` multiplicou o throughput por **7,7× no A1** (`79,3 → 611,1 RPS`) e **11,2× no B1** (`81,4 → 913,2 RPS`).
  - No `EXPLAIN ANALYZE` do PostgreSQL 17 (50k linhas): **`OFFSET 20000`** varreu e descartou **20.020 linhas (`222,39 ms`)**; busca seletiva `LIKE '%4200%'` usou o índice GIN **`pg_trgm` (`5,87 ms`)**.
- **Sobrecarga extrema (`c=96`, bulkhead `64`, pool `16`):**
  - **A1 (VT bloqueante):** aceitou mais requisições (**`793,3 RPS`**, `268` shed `503`), com p99 maior (`612,2 ms`).
  - **B1 (Reativo `Uni`):** descartou cedo para proteger latência (**`589,3 RPS`**, `3.697` shed `503`), com p99 bem menor (`282,1 ms`).
- **Correção científica honesta sobre `B1-par` vs `B1-seq`:**
  - Na Bateria 2 (isolada), `B1-par` havia feito `47,6 RPS` contra `102,3 RPS` do `A1` em `search-offset-count`. Na Matriz 2×2 controlada, **todos** ficaram em **`21–33 RPS`** (`B1-par: 27,2`, `B1-seq: 21,1`, `A1: 27,8`, `A2: 27,2`, `B2: 32,9`) — ou seja, o `Uni.combine` **não** foi o vilão; o PostgreSQL saturou CPU na query.

---

## 5. Como evitar uma pessoa sobrescrever a outra (Concorrência em SaaS)

Guia completo com soluções de código em [`docs/04-concorrencia-e-guia-de-decisao.md`](./docs/04-concorrencia-e-guia-de-decisao.md).

| Cenário | Situação atual nos backends | Como garantir em produção |
| :--- | :--- | :--- |
| **1. Mesmo milissegundo** (50 usuários editando `id=1` juntos) | **✅ Protegido em A1, A2, B1 e B2** (`0` erros `500`, `409 Conflict` e `version` 100% íntegra) | `@Version` + `flush()` (ORM) ou `UPDATE ... WHERE id=? AND version=?` (SQL puro) |
| **2. Aba aberta antiga** (Alice e Bob abrem `v0`, Alice salva, Bob salva 200ms depois) | **❌ `LOST_UPDATE = true`** — Bob sobrescreveu Alice silenciosamente | Cliente envia **`expectedVersion` / `If-Match`** e servidor usa no `WHERE`; UI trata `409`/`412` |
| **3. Cadastro duplicado / clique duplo** (mesmo e-mail ou retry de rede) | Recomendação de arquitetura | **`UNIQUE` no Postgres** (capturar erro `23505` → `409`) + **`Idempotency-Key`** no `POST` |

```mermaid
sequenceDiagram
  actor Alice
  actor Bob
  participant API as Quarkus API
  participant DB as PostgreSQL

  Alice->>API: GET /tasks/2 → 200 (v0)
  Bob->>API: GET /tasks/2 → 200 (v0)
  Alice->>API: PATCH /tasks/2 { title: "Alice", expectedVersion: 0 }
  API->>DB: UPDATE ... WHERE id=2 AND version=0
  DB-->>API: 1 linha (v1)
  API-->>Alice: 200 OK (v1)
  Bob->>API: PATCH /tasks/2 { title: "Bob", expectedVersion: 0 }
  API->>DB: UPDATE ... WHERE id=2 AND version=0
  DB-->>API: 0 linhas! (já está em v1)
  API-->>Bob: 409 Conflict — aviso na UI sem perder edição da Alice
```

---

## 6. Qual arquitetura escolher? (Resumo prático)

| Perfil do seu projeto | Melhor escolha | Por quê |
| :--- | :--- | :--- |
| **SaaS geral (equilíbrio velocidade + manutenção)** | **`A2` (VT + SQL puro)** ou **`A1` híbrido** | Quase o dobro de velocidade do ORM puro, ~209 MB RAM, código linear fácil de debugar |
| **Regras relacionais ricas e evolução rápida de schema** | **`A1` (VT + Panache + jOOQ + Flyway)** | ORM ajuda no domínio complexo; jOOQ/SQL puro cuida das rotas quentes |
| **Gateway, webhooks, ingestão, SSE/WebSocket sem ORM** | **`B1` (Mutiny + Reactive PgClient)** | Alta eficiência de I/O não bloqueante, menor RAM (`198 MB`) e rejeição rápida (`593 req/s`) |
| **Evitar por padrão** | **`B2` (Hibernate Reactive Panache)** | Paga quase todo o custo do ORM **+** a complexidade do código reativo (`Uni`) |
| **Otimização nº 1 (maior que trocar stack)** | **Banco + HTTP certo** | `keyset` > `offset`, índices (`pg_trgm`), cache + `ETag`/`304`, `If-Match`/`expectedVersion` |

---

## 7. Como auditar os dados (Provas)

Tudo o que foi medido está preservado sem edição em [`proof/`](./proof/):
- **Scripts de carga e execução:** [`proof/scripts/`](./proof/scripts/) (`bench.go`, `bench_saas.go`, `bench_matrix.go`, `run_bench.sh`, `run_saas_bench.sh`, `run_matrix.sh`)
- **Resultados brutos (JSON):** [`proof/results/`](./proof/results/) (9 arquivos)
- **Logs completos do Quarkus:** [`proof/logs/`](./proof/logs/) (startup, features instaladas e ausência de erros/leaks)
