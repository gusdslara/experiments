# Quarkus Performance Test — Análise Completa, Matriz 2×2, Segurança e Plano GraalVM

> **Guia rápido desta pasta:** este `README.md` é **autocontido** (todas as explicações de tecnologia, prós/contras, mercado, segurança e resultados principais estão aqui mesmo, **sem abreviações soltas**).
> Os detalhes numéricos sem cortes ficam em **[`docs/`](./docs/)** e todos os scripts, JSONs e logs auditáveis ficam em **[`proof/`](./proof/)**.

| Arquivo | O que você encontra |
| :--- | :--- |
| **Você está aqui:** `README.md` | Apresentação completa, explicação de cada stack, prós/contras, segurança, matriz 2×2, SaaS, concorrência e status GraalVM |
| [`docs/01-arquitetura-e-metodologia.md`](./docs/01-arquitetura-e-metodologia.md) | Hardware, PostgreSQL 17, índices, `EXPLAIN ANALYZE`, paridade e features instaladas |
| [`docs/02-matriz-2x2-detalhada.md`](./docs/02-matriz-2x2-detalhada.md) | **Todos** os números da Matriz 2×2 (`RPS`, `avg`, `p50`, `p95`, `p99`, `max`, status codes) |
| [`docs/03-cenarios-saas-e-rodadas-anteriores.md`](./docs/03-cenarios-saas-e-rodadas-anteriores.md) | Baterias 1 e 2 completas (sobrecarga `c=96`, `OFFSET` vs `Keyset`, busca, carga mista, signup) |
| [`docs/04-concorrencia-e-guia-de-decisao.md`](./docs/04-concorrencia-e-guia-de-decisao.md) | Os 3 problemas de concorrência em SaaS, diagrama Alice & Bob e guia de decisão |
| [`docs/05-auditoria-codigo-e-seguranca.md`](./docs/05-auditoria-codigo-e-seguranca.md) | Auditoria estática linha a linha, LOC dos adaptadores, lacunas de segurança e riscos GraalVM |
| [`docs/06-plano-vps-graalvm-vs-jdk.md`](./docs/06-plano-vps-graalvm-vs-jdk.md) | **Plano pronto para VPS** (OpenJDK 25 Just-in-Time vs Oracle GraalVM 25 Native Image) |
| [`apps/`](./apps/) | **Código-fonte completo** dos 4 backends Quarkus (`A1`, `A2`, `B1`, `B2`) + frontend Svelte 5 |
| [`proof/`](./proof/) | Scripts Go/Shell (`scripts/`), **9 JSONs brutos** (`results/`) e **9 logs do Quarkus** (`logs/`) |

---

## Veredito Executivo em 30 Segundos

| Pergunta | Resposta direta | Evidência medida |
| :--- | :--- | :--- |
| **O que MAIS mudou a performance?** | **Camada de banco (`Hibernate Object-Relational Mapping` vs `Structured Query Language` puro)** — muito mais que o modelo de threads | Remover o Object-Relational Mapping **dobrou o `POST`**, cortou **startup em ~45%** e **memória em ~18–26%** nos dois mundos |
| **Com o mesmo SQL puro, quem venceu?** | **`A2` (Java Virtual Threads + Java Database Connectivity)** na maioria das leituras/escritas; **`B1` (SmallRye Mutiny + Vert.x Reactive PostgreSQL Client)** na rejeição rápida de conflitos | `GET /{id}`: **1.032 vs 903 req/s** · `keyset`: **752 vs 587** · `POST`: **578 vs 532** · `hot-row-race`: **B1 593 vs A2 416 req/s** |
| **Com o mesmo Object-Relational Mapping?** | **Empate prático** — o peso do Hibernate domina a conta | Startup **12,3s vs 11,2s** · RAM **263 vs 253 MB** · `keyset`: **484 vs 479 req/s** |
| **Quando NENHUM framework salva?** | **Query pesada** (`OFFSET` profundo, `COUNT(*)` + ordenação por `CASE`, `LIKE` amplo) | Todos empataram em **~21–33 req/s** em `search-offset-count` (PostgreSQL saturando CPU) |
| **E concorrência no mesmo dado?** | **Mesmo milissegundo:** protegido em todas as 5 configs (`0` erros `500`) · **Aba antiga:** quebra nas duas hoje | 50 usuários juntos → `409 Conflict` íntegro · Alice & Bob (+200ms) → **`LOST_UPDATE = true`** |
| **E OpenJDK 25 vs GraalVM 25 Native?** | **Build nativo documentado e pronto para VPS** (não executado aqui para não crashar a máquina de **3,5 GiB RAM**) | Plano e script prontos em [`docs/06-plano-vps-graalvm-vs-jdk.md`](./docs/06-plano-vps-graalvm-vs-jdk.md) |

---

## 1. O que cada tecnologia significa (sem abreviações) e por que existe

| Variante | Camada de Endpoint (HTTP) | Camada de Persistência (Banco) | Transações | Migrações |
| :--- | :--- | :--- | :--- | :--- |
| **A1** (`backend`) | **Eclipse Vert.x** despachando para **Java Virtual Threads** (`@RunOnVirtualThread`) | **Hibernate Object-Relational Mapping com Panache** (escrita) + **Java Object Oriented Querying (`jOOQ 3.21.10`)** (leitura) sobre **PostgreSQL Java Database Connectivity (JDBC) + Agroal** | **Jakarta Transactions (JTA / Narayana)** com `@Transactional` | **Flyway** (`V1`–`V4`, incluindo índice GIN `pg_trgm`) |
| **A2** (`backend-vt-jdbc`) | **Eclipse Vert.x** despachando para **Java Virtual Threads** (`@RunOnVirtualThread`) | **Java Database Connectivity (JDBC) puro** (`PreparedStatement` + `RETURNING *`) sobre **Agroal** | Desabilitadas (`transactions=disabled`, sem `@Transactional`) | Nenhuma |
| **B1-par / B1-seq** (`backend-reactive`) | **Eclipse Vert.x Event Loop não bloqueante** com **SmallRye Mutiny (`Uni`)** | **Eclipse Vert.x Reactive PostgreSQL Client** (`preparedQuery` + `RETURNING *`, `pipelining-limit=256`; `par` dispara `COUNT`+`SELECT` em paralelo, `seq` em sequência) | Nenhuma (auto-commit reativo) | Nenhuma |
| **B2** (`backend-reactive-panache`) | **Eclipse Vert.x Event Loop não bloqueante** com **SmallRye Mutiny (`Uni`)** | **Hibernate Reactive com Panache** (escrita) + `createNativeQuery` (leitura) sobre **Eclipse Vert.x Reactive PostgreSQL Client** | `Panache.withTransaction(...)` / `withSession(...)` | Nenhuma |

---

## 2. Por que ainda se usa Object-Relational Mapping vs Por que times escolhem SQL puro?

### Object-Relational Mapping (Hibernate com Panache)
- **Por que o mercado ainda usa:** em sistemas corporativos e SaaS com dezenas/centenas de tabelas relacionadas, acelera muito o desenvolvimento de CRUDs, cascata de entidades, controle de versão otimista (`@Version`), dirty-checking automático, validação de schema (`validate`) e integração com Flyway. Reduz SQL repetitivo em fluxos de escrita complexos.
- **Contras reais medidos aqui:** startup **~2× mais lento** (`11,2–12,3s` vs `6,5–6,7s`), **+46 a +54 MB de RAM**, throughput menor em `GET /{id}` (**−39%**), `keyset` (**−18% a −36%**) e `POST` (**−42% a −53%**), além de armadilhas clássicas como *N+1 queries*, *lazy loading* inesperado e dificuldade de otimizar consultas analíticas complexas.

### Sem Object-Relational Mapping (SQL puro / Java Database Connectivity / Reactive PostgreSQL Client)
- **Por que é tendência forte em serviços de alta performance:** previsibilidade total do SQL enviado ao banco, uso nativo de recursos do PostgreSQL (`RETURNING *`, `COUNT(*) FILTER`, `ON CONFLICT`, índices Generalized Inverted Index `pg_trgm`, `keyset` pagination), menor pegada de memória/startup e código de persistência concentrado em **1 único arquivo** (`283` linhas no `A2`, `303` no `B1`).
- **Contras reais:** mais código manual para mapear colunas (`ResultSet` / `Row`) em tabelas grandes, manutenção manual de SQL quando o schema muda e necessidade de **disciplina rigorosa contra vulnerabilidades** (ex.: nunca concatenar entrada de usuário em strings SQL!).

### Abordagem híbrida (a mais adotada em SaaS maduros)
Usar **Hibernate Object-Relational Mapping** apenas onde o domínio relacional complexo economiza tempo do time — e **SQL puro ou Java Object Oriented Querying (`jOOQ`)** nas listagens, buscas, relatórios e rotas quentes!

---

## 3. Segurança e Vulnerabilidades (Auditadas no Código Real)

*(Auditoria linha a linha completa em [`docs/05-auditoria-codigo-e-seguranca.md`](./docs/05-auditoria-codigo-e-seguranca.md).)*

| Risco / Vulnerabilidade | Como é contornado (ou por que existe) | Status real nos 4 backends |
| :--- | :--- | :--- |
| **Injeção de SQL (SQL Injection)** | **Nunca** concatenar texto do usuário no SQL. Usar placeholders parametrizados (`?` no JDBC, `$1..$N` no Reactive PostgreSQL Client, bindings no `jOOQ`) e **`switch` exaustivo (allowlist)** para `ORDER BY`. | **✅ Protegido nos 4.** *(Detalhe no `B2`: `LIMIT`/`OFFSET` são concatenados como inteiros validados `1..100` — sem risco de injeção, mas atrapalha o cache de prepared statements.)* |
| **Mass Assignment & exposição de entidade** | Usar **Java `record` Data Transfer Objects (DTOs)** separados para entrada (`CreateTaskRequest`, `UpdateTaskRequest`) e saída (`TaskResponse`), com Bean Validation (`@NotBlank`, `@Size`, `@Min`, `@Max`). | **✅ Protegido nos 4** (fronteira validada por teste automatizado `ArchUnit`). |
| ***Lost Update* no mesmo milissegundo** | Coluna `version` com `@Version` (Hibernate) ou `UPDATE ... WHERE id=? AND version=?` (SQL puro), retornando HTTP **`409 Conflict`**. | **✅ Protegido nos 4** (`0` erros `500` sob 50 usuários simultâneos). |
| ***Lost Update* de aba aberta (Alice & Bob)** | O frontend **precisa** enviar `expectedVersion` (ou header HTTP `If-Match`) e o servidor deve comparar **essa** versão no `WHERE` — nunca a versão recém-relida do banco. | **❌ Pendente nos 4** (`LOST_UPDATE = true` no teste Alice & Bob). |
| **Cadastro duplicado / clique duplo** | `CONSTRAINT UNIQUE` no PostgreSQL (capturar SQLSTATE `23505` → `409 Conflict`) — *nunca* confiar só em `SELECT` antes de `INSERT` — mais header **`Idempotency-Key`** no `POST`. | **❌ Pendente nos 4** (não há `UNIQUE` de negócio nem `Idempotency-Key`). |
| **Busca `LIKE` abusiva (DoS de CPU)** | Escapar curingas `%`, `_` e `\`, limitar tamanho (`@Size`) do parâmetro `search` e exigir mínimo de caracteres para termos amplos. | **❌ Pendente nos 4** (`search` sem escape nem `@Size`). |
| **Exaustão de pool / efeito cascata** | `@Bulkhead(64)` + `@Timeout(5s)` + `acquisition-timeout=2S` e `leak-detection-interval=10S`. | **✅ Parcial** (`A1`/`A2` têm timeout de aquisição; **`B1`/`B2` não configuram explicitamente**). |
| **Erros não mapeados / Swagger em produção** | Mapear `DateTimeParseException` (`Instant.parse`) para `400` e desativar `swagger-ui.always-include=true` em produção. | **❌ Pendente nos 4** (risco de `500` em cursor inválido). |
| **Autenticação, autorização e Rate Limiting** | Adicionar Quarkus Security (OIDC/JWT) + `@RolesAllowed` + rate limit por usuário/IP no gateway ou aplicação. | **❌ Fora do escopo do benchmark** (não presente nos 4). |

---

## 4. Matriz Fatorial 2×2 — Resultados Visuais

```mermaid
flowchart TB
  subgraph SQL["Banco: SQL puro (sem ORM, RETURNING *)"]
    A2["A2 — Java Virtual Threads + JDBC\nStart: 6,7s | RAM: 209 MB\nGET: 1.032 | Keyset: 752 | POST: 578"]
    B1["B1 — SmallRye Mutiny (Uni) + Reactive PgClient\nStart: 6,5s | RAM: 198–207 MB\nGET: 903 | Keyset: 587 | POST: 532"]
  end
  subgraph ORM["Banco: Hibernate Panache (ORM)"]
    A1["A1 — Java Virtual Threads + Panache + jOOQ\nStart: 12,3s | RAM: 263 MB\nGET: 630 | Keyset: 484 | POST: 270"]
    B2["B2 — SmallRye Mutiny (Uni) + Hibernate Reactive\nStart: 11,2s | RAM: 253 MB\nGET: 552 | Keyset: 479 | POST: 308"]
  end
  A1 -. "Tirou ORM → ~2× mais rápido" .-> A2
  B2 -. "Tirou ORM → ~1,7× mais rápido" .-> B1
  A2 <-->|"Só HTTP/Driver:\nquase empate!"| B1
  A1 <-->|"Só HTTP/Driver:\nquase empate!"| B2
```

| Cenário (PostgreSQL 17, 50.000 linhas, pool `16`, `@Bulkhead(64)`) | A1 (Virtual Threads + ORM/jOOQ) | A2 (Virtual Threads + JDBC puro) | B1-par (Mutiny + Reactive Pg) | B1-seq (Mutiny + Reactive Pg) | B2 (Mutiny + Hibernate Reactive) | Melhor |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| **Cold start (`/q/health/ready`)** | `12.255 ms` | `6.671 ms` | `7.220 ms` | **`6.515 ms`** | `11.153 ms` | **B1-seq / A2** |
| **RAM Idle / Pós-carga** | `232 / 263 MB` | `171 / 209 MB` | **`162 / 198 MB`** | `165 / 207 MB` | `218 / 253 MB` | **B1-par** |
| **`stats-cached-c32`** (Caffeine, 0 DB) | `762,8 req/s` | `880,8 req/s` | `818,9 req/s` | **`933,8 req/s`** | `911,6 req/s` | **B1-seq** |
| **`stats-raw-c32`** (agregação 50k) | `236,9 req/s` | **`267,3 req/s`** | `205,9 req/s` | `248,7 req/s` | `211,6 req/s` | **A2** |
| **`get-by-id-c32`** (PK lookup) | `629,5 req/s` | **`1.032,3 req/s`** | `540,5 req/s`\* | `902,5 req/s` | `551,6 req/s` | **A2** |
| **`keyset-c32`** (O(1) sem `COUNT`) | `484,1 req/s` | **`751,6 req/s`** | `565,3 req/s` | `586,6 req/s` | `479,3 req/s` | **A2** |
| **`post-create-c16`** (`INSERT`) | `270,3 req/s` | **`577,5 req/s`** | `488,6 req/s` | `532,0 req/s` | `307,7 req/s` | **A2** |
| **`search-offset-count-c24`** | `27,8 req/s` | `27,2 req/s` | `27,2 req/s` | `21,1 req/s` | **`32,9 req/s`** | **Empate (DB-bound)** |
| **`mix-realistic-c40`** (8s) | `366,9 req/s` | `373,1 req/s` | **`420,1 req/s`** | `341,0 req/s` | `310,2 req/s` | **B1-par** |
| **`hot-row-race-50u`** (250 `PATCH`) | `175,0 req/s` | `415,9 req/s` | `461,3 req/s` | **`593,1 req/s`** | `230,8 req/s` | **B1-seq** |

*\*Oscilação pontual de GC/CPU (ver [`docs/02-matriz-2x2-detalhada.md`](./docs/02-matriz-2x2-detalhada.md) para `avg`, `p50`, `p95`, `p99`, `max` e leitura causal completa).*

---

## 5. Destaques de SaaS Real (Baterias 1 e 2)

*(Todos os números brutos em [`docs/03-cenarios-saas-e-rodadas-anteriores.md`](./docs/03-cenarios-saas-e-rodadas-anteriores.md).)*

- **Paginação `keyset` vs `OFFSET` (maior ganho prático do projeto):** trocar `list-offset` por `keyset` rendeu **7,7× mais vazão no `A1`** (`79,3 → 611,1 req/s`) e **11,2× no `B1`** (`81,4 → 913,2 req/s`). No `EXPLAIN ANALYZE`, `OFFSET 20000` descartou 20.020 linhas (`222,39 ms`), enquanto busca seletiva no índice GIN `pg_trgm` levou **`5,87 ms`**.
- **Sobrecarga extrema (`c=96`, bulkhead `64`, pool `16`):** **`A1`** aceitou mais requisições (`793,3 req/s`, `268` descartadas `503`, `p99 = 612 ms`); **`B1`** descartou cedo para proteger latência (`589,3 req/s`, `3.697` descartadas `503`, `p99 = 282 ms`).
- **Correção científica honesta:** na Bateria 2 isolada, `B1-par` ficou abaixo de `A1` em `search-offset-count` (`47,6` vs `102,3 req/s`); na Matriz 2×2 controlada, **todos** empataram em `21–33 req/s`, comprovando que o gargalo real era a CPU do PostgreSQL (não o `Uni.combine`).

---

## 6. OpenJDK 25 (Just-in-Time) vs Oracle GraalVM 25 Native Image (Ahead-of-Time)

- **Status:** **pendente de execução na VPS** — na máquina local (**3,5 GiB RAM**), o `native-image` ultrapassou a memória disponível durante `[2/8] Performing analysis...`. Nenhum número nativo foi estimado ou inventado.
- **O que já está pronto para rodar na VPS (8–16 GiB RAM):**
  - Plano passo a passo + tabela-modelo das 10 combinações: [`docs/06-plano-vps-graalvm-vs-jdk.md`](./docs/06-plano-vps-graalvm-vs-jdk.md)
  - Script automatizado completo: [`proof/scripts/run_graalvm_vs_jdk_vps.sh`](./proof/scripts/run_graalvm_vs_jdk_vps.sh)
  - Riscos nativos já auditados no código (`ProblemResponse` sem `@RegisterForReflection`, `jOOQ` sem extensão Quarkus, `Flyway`, falta do profile `native` em `A2`/`B2`): [`docs/05-auditoria-codigo-e-seguranca.md`](./docs/05-auditoria-codigo-e-seguranca.md#4-riscos-específicos-para-graalvm-native-image-verificados-no-código)

---

## 7. Como escolher (Resumo Prático)

1. **`A2` (Java Virtual Threads + SQL puro JDBC)** — melhor equilíbrio geral de **velocidade, RAM e simplicidade** (código linear em 1 arquivo de 283 linhas, startup `6,7s`, `209 MB` RAM).
2. **`A1` (Java Virtual Threads + Hibernate Panache + jOOQ + Flyway)** — ideal quando o domínio relacional é complexo e você usa ORM na escrita e SQL/jOOQ nas leituras quentes.
3. **`B1` (SmallRye Mutiny + Reactive PostgreSQL Client)** — ideal sem ORM para I/O massivo não bloqueante (gateways, streaming, webhooks, menor RAM `198 MB`, rejeição rápida de conflitos `593 req/s`).
4. **`B2` (SmallRye Mutiny + Hibernate Reactive Panache)** — evitar por padrão (paga o custo do ORM **+** a complexidade do código reativo).
5. **Prioridade nº 1 acima da stack:** `keyset` > `OFFSET`, índices `pg_trgm` / B-tree composto, cache + `ETag`/`304`, `expectedVersion`/`If-Match`, `UNIQUE` + `Idempotency-Key` e escape de `LIKE`.
