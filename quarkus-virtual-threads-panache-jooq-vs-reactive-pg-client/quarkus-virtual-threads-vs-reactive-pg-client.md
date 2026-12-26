# Quarkus: Virtual Threads + Panache + jOOQ vs Mutiny + Reactive PgClient

> **Resumo em 30 segundos:** Não existe vencedor absoluto.
> - **Backend B (Mutiny + Reactive PgClient)** ganha de lavada em **startup (1,85×)**, **memória (até −49% RAM sob carga)**, **queries simples / escritas diretas (~2× RPS)** e **velocidade para rejeitar conflitos (2,5×)**.
> - **Backend A (Virtual Threads + Panache + jOOQ)** surpreendeu e **ganhou nos cenários SaaS com carga mista (+40% RPS)**, **busca com `COUNT(*)` (+115% RPS)** e **p99 mais estável** na maioria das leituras encadeadas — além de ter código muito mais simples de manter.
> - **Empate / culpa do banco:** em queries pesadas de varredura/ordenação (`list-offset`) **nenhum dos dois resolve** sozinho; o gargalo é CPU do PostgreSQL.
> - **Alerta de concorrência real:** contra 50 pessoas clicando no **exato mesmo milissegundo**, **ambos** funcionaram sem perder versão (`409 Conflict`, zero erro `500`). Mas contra **Alice e Bob abrindo a tela juntos e salvando com 200ms de diferença**, **ambos sobrescreveram a Alice silenciosamente** porque o `PATCH` ainda não recebe a versão que o cliente estava vendo.

---

## 1. Quem é quem (em linguagem simples)

```mermaid
flowchart LR
  subgraph A["Backend A — Virtual Threads + Panache + jOOQ"]
    A1["HTTP (Vert.x)"] --> A2["Virtual Thread\n(código linear simples)"]
    A2 --> A3["Hibernate Panache\n(escrita / @Version)\nou jOOQ (leitura)"]
    A3 --> A4["Pool JDBC Agroal\n(max-size = 16)"]
    A4 --> PG1["PostgreSQL 17"]
  end

  subgraph B["Backend B — Mutiny + Reactive PgClient"]
    B1["HTTP (Vert.x)"] --> B2["Event Loop\n(Uni / non-blocking)"]
    B2 --> B3["SQL manual\n(zero ORM, zero JTA,\nRETURNING *)"]
    B3 --> B4["Pool Reativo\n(max-size = 16,\npipelining = 256)"]
    B4 --> PG2["PostgreSQL 17"]
  end
```

**Paridade exata aplicada em todos os testes:**
- **Máquina:** 8 vCPUs, 3,5 GiB RAM (um backend por vez, sem disputa de CPU/RAM).
- **Banco:** PostgreSQL 17.12 local com **50.000 linhas** (`ANALYZE` e `VACUUM` antes de cada rodada) e índices B-tree + GIN `pg_trgm`.
- **Configuração igual:** `-Xms128m -Xmx512m`, pool máximo **`16`**, `@Bulkhead(64)`, `@Timeout(5s)`, cache Caffeine **`30S`**, ETag/304 e os mesmos endpoints REST.
- **Startup justo:** no benchmark do A usamos `-Dquarkus.flyway.migrate-at-start=false` para comparar apenas o runtime no mesmo banco já migrado.
- **Ferramentas:** geradores de carga em Go (`bench.go` e `bench_saas.go`), com warmup antes da medição.

---

## 2. Placar Geral: Quando A ganha vs Quando B ganha

| Situação | Quem vence? | Por quê? |
| :--- | :---: | :--- |
| **Cold start / scale-to-zero / serverless** | **B** (`7,0s` vs `13,0s`) | Não inicializa Hibernate ORM, jOOQ nem Narayana JTA |
| **Consumo de RAM (containers pequenos)** | **B** (`165–257 MB` vs `240–388 MB`) | Sem cache de 1º nível, proxies JPA e metadados ORM |
| **CRUD simples (`GET /{id}`, `POST`)** | **B** (~**2,1×** mais RPS) | 1 query binária `INSERT ... RETURNING` vs persist + JTA + flush |
| **Agregação simples sem cache (`stats/raw`)** | **B** (**1,94×** mais RPS) | Menos overhead de driver/abstração em cima da query |
| **Cadastro + leitura imediata (`POST → GET`)** | **B** (**1,40×** mais RPS) | Pipeline de escrita mais leve (mas p99 do A foi menor) |
| **50 usuários brigando no mesmo registro** | **B** (**2,50×** req/s rejeitando) | `UPDATE ... WHERE version = ?` falha rápido sem abrir transação JPA |
| **Busca com `COUNT(*)` sob pool limitado (`16`)** | **A** (**2,15×** mais RPS) | A usa 1 conexão por vez; B dispara `COUNT` + `SELECT` em paralelo e dobra a fila do pool |
| **Tráfego SaaS misto realista (`c=40`)** | **A** (**+40% RPS**, p99 **−38%**) | Isolamento por Virtual Thread + menos contenção de pool e melhor cauda (p99) |
| **Estabilidade de p99 em leitura encadeada / busca** | **A** (`343ms` vs `463ms` / `76ms` vs `196ms`) | Menos variação de latência de cauda quando há mistura de queries |
| **Sobrecarga extrema (`c=96 > bulkhead=64`)** | **Depende** | **A** aceita mais RPS (`793`); **B** protege latência descartando cedo (`503`, p99 `282ms`) |
| **Query cara (`list-offset` com `CASE` sort)** | **Empate** (`79` vs `81 RPS`) | O PostgreSQL satura CPU; trocar framework não resolve query ruim |
| **Produtividade do time / regras complexas** | **A** | Código linear, fácil de debugar, Hibernate + Flyway + jOOQ tipado |

> [!TIP]
> **Achado mais valioso desse teste:** o **Backend B** perdeu para o **A** em `saas-search-offset-count` (`47,6` vs `102,3 RPS`) porque `PgTaskAdapter.java` dispara `COUNT(*)` e `SELECT` **em paralelo** via `Uni.combine().all()`. Com pool de `16` conexões e `24` usuários chegando juntos, isso gera **48 pedidos de conexão simultâneos** — o dobro da contenção — e tempestade de scans no Postgres. Em pool pequeno, **serializar** queries caras dentro da mesma request costuma vencer paralelizar.

---

## 3. Resultados Detalhados — Bateria 1 (Endpoints Isolados)

| Cenário | Concorrência | Backend A (VT + ORM + jOOQ) | Backend B (Mutiny + PgClient) | Vencedor |
| :--- | :---: | :---: | :---: | :---: |
| **Cold start até `/q/health/ready`** | — | `12.950 ms` (Quarkus: `12,14s`) | `7.011 ms` (Quarkus: `5,97s`) | **B (1,85× mais rápido)** |
| **RAM Idle / Pós-carga** | — | `240 MB` / `374 MB` | `165 MB` / `257 MB` | **B (−31% RAM)** |
| `stats-cached` (Caffeine, 0 DB) | `32` | `640,7 RPS` · p50 `35,5ms` · p99 `250,4ms` | `795,2 RPS` · p50 `30,1ms` · p99 `223,6ms` | **B (+24%)** |
| `stats-raw` (`COUNT(*) FILTER`, 50k) | `32` | `135,8 RPS` · p50 `225,6ms` · p99 `589,7ms` | `263,8 RPS` · p50 `117,7ms` · p99 `197,3ms` | **B (1,94× · p99 3× menor)** |
| `keyset` (O(1) sem `COUNT(*)`) | `32` | `611,1 RPS` · p50 `48,5ms` · p99 `128,4ms` | `913,2 RPS` · p50 `32,3ms` · p99 `80,4ms` | **B (+49% · p99 −37%)** |
| `list-offset` (`COUNT` + `CASE` sort) | `32` | `79,3 RPS` · p50 `391,1ms` · p99 `564,7ms` | `81,4 RPS` · p50 `383,4ms` · p99 `503,7ms` | **Empate (+2,6%)** |
| `get-by-id` (PK lookup) | `32` | `808,1 RPS` · p50 `36,1ms` · p99 `98,0ms` | `1.717,4 RPS` · p50 `17,2ms` · p99 `42,9ms` | **B (2,13× · p99 2,3× menor)** |
| `post-create` (insert + invalidate) | `16` | `387,1 RPS` · p50 `39,3ms` · p99 `81,7ms` | `834,2 RPS` · p50 `18,4ms` · p99 `37,4ms` | **B (2,16× · p99 2,2× menor)** |
| `keyset-c96-overload` (pool `16`, bh `64`) | `96` | `793,3 RPS` (`268` shed) · p50 `99,5ms` · p99 `612,2ms` | `589,3 RPS` (`3697` shed) · p50 `39,3ms` · p99 `282,1ms` | **Trade-off (A: vazão / B: p99)** |

*Zero erros `500`, zero timeouts e zero leaks de pool em ambos.*

---

## 4. Resultados Detalhados — Bateria 2 (SaaS Real: 50.000 conversas)

Primeiro, validamos os planos de execução direto no PostgreSQL 17 (`EXPLAIN ANALYZE`):
- **Busca textual seletiva (`LIKE '%4200%'`)**: usa os índices GIN `idx_tasks_title_trgm` + `idx_tasks_desc_trgm` (`BitmapOr`) → **`5,87 ms`**.
- **Paginação funda (`OFFSET 20000 LIMIT 20`)**: percorre e joga fora 20.020 registros (585 buffers) só para devolver 20 linhas → **`222,39 ms`**.

| Cenário SaaS Real | Concorrência | Backend A (VT + ORM + jOOQ) | Backend B (Mutiny + PgClient) | Leitura Prática |
| :--- | :---: | :---: | :---: | :--- |
| `saas-offset-deep-p1000` (`OFFSET 20000`) | `24` | `167,2 RPS` · p50 `132,7ms` · p99 `372,4ms` | `209,9 RPS` · p50 `110,0ms` · p99 `212,0ms` | **B +25%**, mas ambos pagam caro no banco |
| `saas-keyset-5page-scroll` (5 págs = 100 itens) | `24` | `100,2` sessões/s · p50 `236,5ms` · **p99 `343,3ms`** | **`113,4` sessões/s** · p50 `189,3ms` · p99 `462,9ms` | B carrega +13%; **A tem p99 bem melhor** |
| `saas-search-keyset` (busca com `pg_trgm`) | `24` | `683,2 RPS` · p50 `32,8ms` · **p99 `76,4ms`** | `694,4 RPS` · p50 `26,4ms` · p99 `195,7ms` | RPS empatado; **A tem p99 2,56× menor** |
| `saas-search-offset-count` (busca + `COUNT`) | `24` | **`102,3 RPS`** · p50 `164,5ms` · **p99 `707,5ms`** | `47,6 RPS` · p50 `347,6ms` · p99 `1.452,8ms` | **A 2,15× mais rápido** (pool sem fila dupla) |
| `saas-mix-realistic-c40` (35% feed, 20% get, 20% stats, 10% busca, 10% POST, 5% PATCH) | `40` | **`628,6 RPS`** · p50 `57,2ms` · **p99 `172,8ms`** | `449,0 RPS` · p50 `76,6ms` · p99 `277,3ms` | **A +40% RPS e p99 −38%** |
| `saas-signup-then-read-c32` (`POST → GET`) | `32` | `305,3 RPS` · p50 `101,3ms` · **p99 `198,3ms`** | **`427,6 RPS`** · p50 `61,9ms` · p99 `259,5ms` | **B +40% RPS**; A com p99 menor |
| **RAM pós-carga SaaS** | — | `388 MB` | **`199 MB`** | **B usa metade da RAM** |

> [!NOTE]
> **Por que `keyset` sempre vence `offset`?** Nos testes de isolamento, sair de `list-offset` para `keyset` multiplicou o throughput por **7,7× no A** (`79 → 611 RPS`) e **11,2× no B** (`81 → 913 RPS`). Em feeds de conversas/mensagens/notificações, use **sempre keyset** e só rode `COUNT(*)` sob demanda ou cacheado.

---

## 5. Como evitar uma pessoa quebrar a edição da outra (Concorrência Real em SaaS)

Você perguntou exatamente a dor número 1 de SaaS: *"muitos usuários fazendo o mesmo cadastro ou mudando o mesmo dado ao mesmo tempo — como controla para não quebrar?"*

Existem **3 problemas diferentes**, e testamos os dois primeiros na prática nos seus backends.

### Problema 1 — 50 usuários salvando o MESMO registro no exato mesmo milissegundo (✅ Já protegido!)

Rodamos `saas-hot-row-race-50u`: **5 ondas de 50 usuários simultâneos** (= 250 `PATCH`es) no mesmo `id=1`.

| Backend | Sucessos (`200 OK`) | Bloqueios limpos (`409 Conflict`) | Erros `500` | Versão no banco | Velocidade total | p99 |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| **Backend A** (`@Version` Hibernate) | `21` | `229` | **`0`** | `0 → 21` (100% íntegro) | `253,3 req/s` | `260,1 ms` |
| **Backend B** (`WHERE version = $7`) | `19` | `231` | **`0`** | `0 → 19` (100% íntegro) | **`633,4 req/s`** | **`111,3 ms`** |

**Por que funcionou?**
- **No A:** o Hibernate executa `UPDATE tasks SET ..., version = version + 1 WHERE id = ? AND version = ?`. Se outra transação já incrementou a versão, o driver retorna `0` linhas afetadas → `OptimisticLockException` → `GlobalExceptionMapper.java` devolve **`409 Conflict`**.
- **No B:** o SQL manual em `PgTaskAdapter.java` faz o mesmo `WHERE id = $6 AND version = $7 RETURNING ...` → sem linha retornada, lança `ConcurrentModificationException` → `GlobalExceptionMapper.java` devolve **`409 Conflict`**.

### Problema 2 — Alice e Bob abrem a mesma tela, Alice salva, e Bob salva 200ms depois (❌ HOJE QUEBRA NOS DOIS!)

Rodamos `saas-stale-tab-overwrite` e o resultado foi **idêntico nos dois backends**:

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
  DB-->>API: 1 linha (agora version=1)
  API-->>Alice: 200 { title: "Alice", version: 1 }

  Bob->>API: PATCH /tasks/2 { title: "Bob", expectedVersion: 0 }
  API->>DB: UPDATE ... WHERE id=2 AND version=0
  DB-->>API: 0 linhas! (banco já está em version=1)
  API-->>Bob: 409 Conflict ("Alguém alterou esse registro")
```

**Por que hoje perde a edição da Alice?**
Porque `UpdateTaskRequest.java` não recebe `version` (nem o header HTTP `If-Match`). Então quando Bob salva 200ms depois, o servidor **lê do banco a versão `1` recém-salva pela Alice** e grava a `2` por cima dela sem perceber que Bob estava olhando para a tela da versão `0`.

**Como corrigir (simples nos dois backends):**
1. Adicionar `Long expectedVersion` no `UpdateTaskRequest` (ou exigir o header `If-Match: "0"`).
2. Usar essa versão no `WHERE id = ? AND version = ?` (em vez da versão relida do banco).
3. No frontend Svelte, quando receber `409 Conflict` / `412 Precondition Failed`, exibir um aviso amigável: *"Outra pessoa alterou este item enquanto você editava — recarregar ou comparar mudanças?"* (em vez de salvar por cima).

### Problema 3 — Dois usuários fazendo o mesmo cadastro ou clique duplo

Para cadastro/criação (ex.: e-mail, CPF, slug, criação de conversa única):
- **Regra no banco (obrigatória):** `CONSTRAINT UNIQUE (email)` (ou índice único composto `(tenant_id, slug)`). Nunca confie apenas em *"fazer `SELECT` antes do `INSERT`"* — sob concorrência, os dois `SELECT` passam e ambos tentam inserir!
- **Tratamento na API:** capturar erro `23505` (`unique_violation` do PostgreSQL) ou usar `INSERT ... ON CONFLICT DO NOTHING` e responder **`409 Conflict`** com mensagem clara.
- **Clique duplo no botão "Salvar":** enviar um header **`Idempotency-Key: <uuid>`** gerado pelo frontend + desabilitar o botão durante o request; se o usuário clicar 2× (ou a rede repetir), o servidor retorna o mesmo resultado sem criar duplicado.

### Resumo: qual controle usar em cada caso de SaaS?

| Caso de uso | Técnica recomendada | Como funciona |
| :--- | :--- | :--- |
| Edição de perfil, título, tarefa, ticket | **Optimistic Lock** (`version` + `If-Match` / `expectedVersion`) | Não segura lock no banco enquanto o usuário pensa; barra sobrescrita com `409` |
| Saldo bancário, estoque, contador | **`UPDATE` atômico** (`SET saldo = saldo - $1 WHERE saldo >= $1`) ou **Pessimistic Lock** (`SELECT ... FOR UPDATE`) | Impede saldo negativo mesmo com 1.000 compras/s |
| Cadastro único (e-mail, CNPJ, slug) | **`UNIQUE` no Postgres** + captura de `23505` → `409` | A única garantia 100% à prova de race condition |
| Clique duplo / retry de rede em `POST` | **`Idempotency-Key`** + desabilitar botão | Evita cobrança ou cadastro duplicado |
| Edição estilo Google Docs / Notion | **PATCH por campo / CRDT / WebSocket** | Só faz sentido se duas pessoas digitam no mesmo texto ao vivo |

---

## 6. Guia de Decisão: Qual escolher?

- **Escolha o Backend A (`backend` — Virtual Threads + Panache + jOOQ)** se:
  - Seu SaaS tem **regras de negócio ricas**, várias tabelas, migrações evoluindo sempre (Flyway), relatórios/filtros dinâmicos (jOOQ) e um time que quer **velocidade de entrega e código simples de depurar**.
  - Você já viu que em **tráfego misto realista (`628` vs `449 RPS`)** e **p99** ele aguentou melhor do que o B sem precisar tunar nada mirabolante.
- **Escolha o Backend B (`backend-reactive` — Mutiny + Reactive PgClient)** se:
  - Você quer **máxima economia de RAM/CPU na nuvem** (`199 MB` vs `388 MB`!), **cold start rápido (`7s` vs `13s`)** ou **microsserviço de altíssima vazão** focado em I/O simples (CRUD direto, ingestão de eventos, webhooks, chat/API gateway).
  - Mas **ajuste o `search()`** para não abrir 2 conexões simultâneas em pool pequeno (`COUNT` + `SELECT` paralelos derrubaram o RPS pela metade no teste!).

---

## 7. Próximas Melhorias Rápidas Encontradas no Teste

1. **Corrigir *lost update* humano (A e B):** incluir `expectedVersion` (ou header `If-Match`) no `PATCH /api/v1/tasks/{id}` e tratar `409 Conflict` na UI Svelte.
2. **Backend B — pool & config:**
   - Remover as 2 chaves ignoradas em `application.properties` (`quarkus.datasource.reactive.max-wait-queue-size` e `prepared-statement-cache-max-size`).
   - Testar `search()` sequencial (ou `COUNT(*) OVER()` em 1 query só!) em vez de `Uni.combine` de 2 queries quando o pool for pequeno.
3. **Frontend Svelte:** usar `/api/v1/tasks/keyset` para listagens/feeds infinitos e `/api/v1/tasks/stats` (com cache + `ETag`/`If-None-Match`) para os cards de contagem.
4. **Arquivos brutos da medição:**
   - Bateria 1: `backend_a_vt.json` · `backend_b_reactive.json`
   - Bateria 2 (SaaS): `backend_a_vt_saas.json` · `backend_b_reactive_saas.json`
