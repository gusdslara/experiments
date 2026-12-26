# 03 — Cenários SaaS e Rodadas Anteriores (A1 vs B1)

Este arquivo preserva integralmente os números das **duas primeiras baterias** (executadas antes de adicionarmos `A2` e `B2`). Elas incluem testes complementares que **não** foram repetidos na Matriz 2×2 — principalmente **`list-offset` vs `keyset`**, **sobrecarga `c=96`**, **scroll fundo `OFFSET 20000`**, **scroll encadeado de 5 páginas**, **signup + leitura imediata** e **`saas-stale-tab-overwrite` (Alice & Bob)**.

Fontes brutas:
- Bateria 1: [`../proof/results/backend_a_vt.json`](../proof/results/backend_a_vt.json) e [`../proof/results/backend_b_reactive.json`](../proof/results/backend_b_reactive.json)
- Bateria 2 (SaaS): [`../proof/results/backend_a_vt_saas.json`](../proof/results/backend_a_vt_saas.json) e [`../proof/results/backend_b_reactive_saas.json`](../proof/results/backend_b_reactive_saas.json)

---

## 1. Bateria 1 — Endpoints Isolados e Sobrecarga (`A1` vs `B1`)

- **A1:** cold start `12.950 ms` (Quarkus: `12,142s`) · RAM idle `240 MB` → pós-carga `374 MB`
- **B1:** cold start `7.011 ms` (Quarkus: `5,967s`) · RAM idle `165 MB` → pós-carga `257 MB`

| Cenário | Concorrência | A1 — RPS (avg / p50 / p95 / p99 / max) | B1 — RPS (avg / p50 / p95 / p99 / max) | Shed (`503`) |
| :--- | :---: | :--- | :--- | :---: |
| `stats-cached-c32` | `32` | `640,7` (`49,75` / `35,54` / `199,32` / `250,37` / `331,09ms`) | **`795,2`** (`40,06` / `30,14` / `93,29` / `223,62` / `380,23ms`) | `0` / `0` |
| `stats-raw-c32` | `32` | `135,8` (`234,38` / `225,60` / `398,90` / `589,68` / `859,47ms`) | **`263,8`** (`120,48` / `117,71` / `172,11` / `197,32` / `240,02ms`) | `0` / `0` |
| `keyset-c32` | `32` | `611,1` (`52,17` / `48,45` / `97,43` / `128,39` / `199,74ms`) | **`913,2`** (`34,89` / `32,30` / `62,88` / `80,36` / `122,29ms`) | `0` / `0` |
| `list-offset-c32` | `32` | `79,3` (`396,42` / `391,14` / `526,63` / `564,71` / `683,77ms`) | `81,4` (`385,24` / `383,36` / `476,09` / `503,74` / `529,09ms`) | `0` / `0` |
| `get-by-id-c32` | `32` | `808,1` (`39,47` / `36,14` / `74,81` / `97,95` / `166,68ms`) | **`1.717,4`** (`18,59` / `17,23` / `33,62` / `42,86` / `62,12ms`) | `0` / `0` |
| `post-create-c16` | `16` | `387,1` (`41,20` / `39,30` / `65,46` / `81,65` / `112,19ms`) | **`834,2`** (`19,10` / `18,41` / `30,94` / `37,38` / `51,81ms`) | `0` / `0` |
| `keyset-c96-overload` | `96` | **`793,3`** (`113,34` / `99,50` / `209,56` / `612,20` / `996,27ms`) | `589,3` (`79,56` / `39,34` / `187,56` / **`282,12`** / `861,93ms`) | `268` / `3.697` |

**Destaque de arquitetura:**
- **`keyset` vs `list-offset`:** `+671%` (**7,7×**) no A1 (`79,3 → 611,1`) e `+1.022%` (**11,2×**) no B1 (`81,4 → 913,2`).
- **`keyset-c96-overload` (pool `16`, bulkhead `64`):** A1 aceitou mais requisições (`4.822 ok`, `268 shed`); B1 protegeu latência rejeitando o excesso imediatamente com `503` (`3.571 ok`, `3.697 shed`, p99 `282ms` vs `612ms`).

---

## 2. Bateria 2 — Cenários Reais de SaaS (50.000 conversas/tarefas)

- **A1:** startup interno `12,339s` · RAM pós-carga `388 MB`
- **B1:** startup interno `4,602s` · RAM pós-carga **`199 MB`**

| Cenário SaaS | c | A1 — RPS (avg / p50 / p95 / p99 / max) | B1 — RPS (avg / p50 / p95 / p99 / max) | Status / Notas |
| :--- | :---: | :--- | :--- | :--- |
| `saas-offset-deep-p1000` (`OFFSET 20000`) | `24` | `167,2` (`142,60` / `132,66` / `236,72` / `372,38` / `631,18ms`) | **`209,9`** (`113,64` / `110,01` / `160,83` / `212,00` / `352,77ms`) | A1: `1017` · B1: `1273` (`200`) |
| `saas-keyset-5page-scroll` (5 págs = 100 itens) | `24` | `100,2` sess/s (`236,80` / `236,54` / `308,73` / **`343,30`** / `385,17ms`) | **`113,4`** sess/s (`206,16` / `189,27` / `363,27` / `462,90` / `609,22ms`) | A1: `612` · B1: `703` (`200`) |
| `saas-search-keyset` (GIN `pg_trgm`) | `24` | `683,2` (`35,02` / `32,84` / `59,67` / **`76,41`** / `128,35ms`) | **`694,4`** (`34,39` / `26,36` / `79,16` / `195,68` / `256,06ms`) | A1: `4115` · B1: `4185` (`200`) |
| `saas-search-offset-count` (busca + `COUNT`) | `24` | **`102,3`** (`229,26` / `164,45` / `589,42` / **`707,49`** / `830,56ms`) | `47,6` (`467,93` / `347,60` / `1.232,30` / `1.452,75` / `1.611,72ms`) | A1: `643` · B1: `322` (`200`)\* |
| `saas-mix-realistic-c40` (10s) | `40` | **`628,6`** (`63,34` / `57,17` / `126,46` / **`172,78`** / `291,64ms`) | `449,0` (`88,70` / `76,63` / `196,89` / `277,27` / `434,81ms`) | A1: `5666×200, 656×201` · B1: `4072×200, 447×201` |
| `saas-signup-then-read-c32` (`POST → GET`) | `32` | `305,3` (`104,26` / `101,25` / `160,15` / **`198,30`** / `333,84ms`) | **`427,6`** (`74,08` / `61,91` / `208,12` / `259,53` / `316,50ms`) | A1: `1848` · B1: `2581` (`200`) |
| `saas-hot-row-race-50u` (250 `PATCH`) | `50` | `253,3` (`124,88` / `123,36` / `229,40` / `260,13` / `268,39ms`) | **`633,4`** (`59,02` / `55,63` / `106,51` / `111,30` / `112,67ms`) | A1: `21×200, 229×409` (`v0→21`) · B1: `19×200, 231×409` (`v0→19`) |
| `saas-stale-tab-overwrite` (Alice & Bob) | `2` | **`LOST_UPDATE = true`** (`v0 → v2`, final: Bob) | **`LOST_UPDATE = true`** (`v0 → v2`, final: Bob) | Ambos retornaram `200` para Alice e Bob |

*\*Atualização científica:* inicialmente atribuímos a queda de `B1` em `saas-search-offset-count` ao `Uni.combine().all()`. Na Matriz 2×2 controlada ([`02-matriz-2x2-detalhada.md`](./02-matriz-2x2-detalhada.md)), `B1-par` (`27,2 RPS`) e `B1-seq` (`21,1 RPS`) empataram com `A1` (`27,8`) e `A2` (`27,2`), mostrando que **não** foi o `Uni.combine` isoladamente — a query pesada saturou a CPU do PostgreSQL.
