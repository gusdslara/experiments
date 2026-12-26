# 05 — Auditoria Factual de Código, Segurança e Custos de Manutenção

Auditoria estática direta dos 4 projetos backend do experimento (sem abreviações nos nomes das tecnologias).

---

## 1. Stack Completa de Cada Variante (sem abreviações)

### Base compartilhada pelos 4 projetos
- **Plataforma e linguagem:** Quarkus Bill of Materials `3.40.2.1`, Java `25`, Maven Compiler Plugin `3.15.0` (`parameters=true`), Maven Surefire Plugin `3.5.6`.
- **Hypertext Transfer Protocol (HTTP) e serialização:** Quarkus Representational State Transfer (`quarkus-rest`, baseado em Eclipse Vert.x) + Jackson JavaScript Object Notation (`quarkus-rest-jackson`).
- **Injeção de dependências:** Quarkus ArC Contexts and Dependency Injection (`quarkus-arc`).
- **Cross-Origin Resource Sharing (CORS):** habilitado para `http://localhost:5173,http://127.0.0.1:5173` (métodos `GET,POST,PATCH,PUT,DELETE,OPTIONS`; headers `accept,authorization,content-type,x-requested-with,if-none-match`).
- **Validação de entrada:** Hibernate Validator (`quarkus-hibernate-validator`).
- **Tolerância a falhas:** SmallRye Fault Tolerance (`quarkus-smallrye-fault-tolerance`).
- **Cache em memória:** Quarkus Cache com Caffeine (`quarkus-cache`, cache `tasks-stats`, `expire-after-write=30S`, `maximum-size=16`).
- **Observabilidade e documentação:** SmallRye Health (`quarkus-smallrye-health`), SmallRye Open Application Programming Interface (`quarkus-smallrye-openapi`, com `quarkus.swagger-ui.always-include=true`), Micrometer Prometheus Registry (`quarkus-micrometer-registry-prometheus` em `/q/metrics`).
- **Dependências exclusivas de teste (`<scope>test</scope>`):** Quarkus JUnit (`quarkus-junit`), REST Assured (`rest-assured`), ArchUnit JUnit 5 (`1.5.1`).

### Diferenças exatas entre as 4 variantes

| Dimensão | `backend` (**A1**) | `backend-vt-jdbc` (**A2**) | `backend-reactive` (**B1**) | `backend-reactive-panache` (**B2**) |
| :--- | :--- | :--- | :--- | :--- |
| **Modelo de execução HTTP / concorrência** | Eclipse Vert.x Event Loop despachando para **Java Virtual Threads** (`@RunOnVirtualThread`) | Eclipse Vert.x Event Loop despachando para **Java Virtual Threads** (`@RunOnVirtualThread`) | **Eclipse Vert.x Event Loop não bloqueante** com **SmallRye Mutiny (`Uni`)** e `CompletionStage` | **Eclipse Vert.x Event Loop não bloqueante** com **SmallRye Mutiny (`Uni`)** e `CompletionStage` |
| **Camada de persistência** | **Hibernate Object-Relational Mapping com Panache** (escrita/busca/deleção) + **Java Object Oriented Querying (`jOOQ 3.21.10`)** (leitura/paginação/agregação) | **Java Database Connectivity (JDBC) puro** com `PreparedStatement` via `javax.sql.DataSource` | **Eclipse Vert.x Reactive PostgreSQL Client** (`io.vertx.mutiny.sqlclient.Pool` + prepared queries; flag `tasks.search.parallel` controla `COUNT` paralelo) | **Hibernate Reactive com Panache** (escrita/busca/deleção) + `Mutiny.SessionFactory#createNativeQuery` (leitura/paginação/agregação) |
| **Driver e pool de conexões** | PostgreSQL Java Database Connectivity + **Agroal** (transitivo): `min-size=4`, `max-size=16`, `acquisition-timeout=2S`, `leak-detection-interval=10S`, `preparedStatementCacheQueries=256`, `preparedStatementCacheSizeMiB=5` | PostgreSQL Java Database Connectivity + **Agroal** (explícito): mesmos parâmetros de pool de A1, `devservices.enabled=false` | **Reactive PostgreSQL Client**: `max-size=16`, `cache-prepared-statements=true`, `postgresql.pipelining-limit=256`, `devservices.enabled=false` *(sem `acquisition-timeout` nem `leak-detection-interval` explícitos)* | **Reactive PostgreSQL Client**: mesmos parâmetros de B1 *(sem `acquisition-timeout` nem `leak-detection-interval` explícitos)* |
| **Transações** | **Jakarta Transactions (JTA / Narayana)** com `@Transactional` em `create`, `update`, `delete` | **Desabilitadas** (`quarkus.datasource.jdbc.transactions=disabled`, sem `@Transactional`) | **Nenhuma** (auto-commit por comando reativo único) | **Hibernate Reactive** (`Panache.withTransaction(...)` nas escritas; `Panache.withSession(...)` nas leituras) |
| **Migrações de banco** | **Flyway** (`migrate-at-start=true`, `baseline-on-migrate=true`, `db/migration` e `db/migration-pg` com índice Generalized Inverted Index `pg_trgm`) | Nenhuma | Nenhuma no `pom.xml` *(arquivos SQL existem sem uso no diretório de recursos)* | Nenhuma |
| **Profile Maven `native` (GraalVM)** | Presente (+ Maven Failsafe Plugin) | **Ausente** (adicionar antes de compilar na VPS) | Presente (+ Maven Failsafe Plugin) | **Ausente** (adicionar antes de compilar na VPS) |

---

## 2. Tamanho e Complexidade da Camada de Persistência

Contagem de `src/main/java/com/gustavolara/tasks/adapter/out/persistence/**/*.java`:

| Variante | Arquivos de persistência | Linhas totais | Linhas efetivas (sem branco/comentário) | Total de arquivos `src/main/java` | Detalhamento |
| :--- | :---: | :---: | :---: | :---: | :--- |
| **A1** (`backend`) | `5` | `332` | `278` | `37` | `JooqConfig.java` (23/20), `TaskJooqQueryAdapter.java` (191/161), `TaskJpaEntity.java` (45/35), `TaskPanacheRepository.java` (7/5), `TaskPersistenceAdapter.java` (66/57) |
| **A2** (`backend-vt-jdbc`) | `1` | `283` | `252` | `33` | `JdbcTaskAdapter.java` (283/252) |
| **B1** (`backend-reactive`) | `1` | `303` | `262` | `33` | `PgTaskAdapter.java` (303/262) |
| **B2** (`backend-reactive-panache`) | `3` | `322` | `281` | `35` | `ReactivePanacheTaskAdapter.java` (270/241), `TaskEntity.java` (45/35), `TaskReactiveRepository.java` (7/5) |

---

## 3. Segurança e Vulnerabilidades: O que JÁ está protegido vs O que FALTA

### Proteções já presentes no código
1. **Proteção contra Injeção de Structured Query Language (SQL Injection):**
   - **A1:** Java Object Oriented Querying vincula todos os valores como parâmetros; `ORDER BY` usa `switch` exaustivo sobre enum `SortField`.
   - **A2:** `PreparedStatement` com `?` para todos os valores (incluindo `LIMIT`/`OFFSET`); `ORDER BY` com `switch` exaustivo.
   - **B1:** Vert.x prepared queries com `$1..$N` para todos os valores (incluindo `LIMIT`/`OFFSET`); `ORDER BY` com `switch` exaustivo.
   - **B2:** parâmetros `?1..?N` para filtros/cursores e `ORDER BY` com `switch` exaustivo. *(Ponto de atenção: `LIMIT` e `OFFSET` são concatenados na string como inteiros validados `1..100` e `page >= 0` — não permite SQL Injection, mas **prejudica o cache de prepared statements** em combinações distintas de página/tamanho.)*
2. **Validação de entrada e invariantes de domínio:** `@NotNull @Valid` nos corpos `POST`/`PATCH`, `@NotBlank` no título de criação, `@Size(max=160)` em `title`, `@Size(max=1000)` em `description`, `@Min(0)` em `page`, `@Min(1) @Max(100)` em `size`, além de `CHECK (priority IN ('LOW','MEDIUM','HIGH'))` no PostgreSQL.
3. **Prevenção de *Mass Assignment* e exposição de entidade:** todos os endpoints recebem/retornam **Java `record` Data Transfer Objects** (`CreateTaskRequest`, `UpdateTaskRequest`, `TaskResponse`, etc.); nenhuma entidade Jakarta Persistence vaza na API, garantido por teste **ArchUnit**.
4. **Mapeamento padronizado de erros (`GlobalExceptionMapper`):** `400` (validação/domínio), `404` (não encontrado), `409` (conflito de versão), `503` (Bulkhead cheio), `504` (Timeout).
5. **Proteção contra sobrecarga básica:** `@Timeout(5s)` e `@Bulkhead(64)` em todos os 4; `acquisition-timeout=2S` e `leak-detection-interval=10S` em `A1` e `A2`.
6. **Cache condicional:** `GET /api/v1/tasks/stats` gera Entity Tag (`ETag`), `Cache-Control: max-age=5` e responde `304 Not Modified`.

### Lacunas reais de segurança/robustez encontradas (para corrigir em produção)
1. ***Lost Update* entre abas abertas (todos os 4):** `UpdateTaskRequest` não recebe `expectedVersion` e `PATCH`/`DELETE` não verificam `If-Match`.
2. **Sem `Idempotency-Key` (todos os 4):** retries de rede ou clique duplo em `POST` podem criar registros duplicados.
3. **Sem `UNIQUE` de chave de negócio (todos os 4):** `V1` tem apenas `PRIMARY KEY (id)` e `CHECK (priority ...)`.
4. **Sem escape de curingas `LIKE` (`%`, `_`, `\`) e sem `@Size` em `search` (todos os 4):** facilita buscas excessivamente amplas (risco de degradação / negação de serviço por CPU no PostgreSQL).
5. **Sem autenticação/autorização nem rate limiting por cliente (todos os 4):** apenas `@Bulkhead(64)` global.
6. **Exceções não mapeadas:** `Instant.parse(cursorCreatedAt)` sem tratamento de `DateTimeParseException` (pode retornar `500` em vez de `400`); `JdbcTaskAdapter` encapsula `SQLException` em `RuntimeException` genérica.
7. **Pool reativo sem timeout explícito (`B1` e `B2`):** falta configurar tempo máximo de espera na fila e detecção de vazamento.
8. **Swagger User Interface forçada ligada em produção (todos os 4):** `quarkus.swagger-ui.always-include=true` (também aumenta tamanho do binário nativo).
9. **Deleção concorrente durante `PATCH` (`A2`, `B1`, `B2`):** retorna `409 Conflict` em vez de `404 Not Found` se a linha sumir entre `findById` e `update`.

---

## 4. Riscos Específicos para GraalVM Native Image (verificados no código)

1. **`ProblemResponse` Java `record` sem `@RegisterForReflection` (todos os 4):** como é retornado dentro de `Response.status(...).entity(...)` (sem tipo genérico estático no método do recurso), o Jackson pode falhar ao serializar JSON de erro (`400`/`404`/`409`) no binário nativo. **Validar no smoke test da VPS!**
2. **Java Object Oriented Querying (`A1` apenas):** dependência bruta `org.jooq:jooq` `3.21.10` sem extensão Quarkus — faz reflexão/descoberta `ServiceLoader` em runtime e costuma exigir configuração extra de reachability metadata no GraalVM.
3. **Flyway em duas pastas (`A1` apenas):** verificar inclusão dos recursos `db/migration-pg/V4__add_pg_trgm_index.sql` no binário nativo.
4. **Hibernate Object-Relational Mapping / Hibernate Reactive (`A1` e `B2`):** usam proxies/bytecode em build-time (campos públicos ajudam), mas consomem mais RAM na fase de análise do `native-image`.
5. **Perfis Maven ausentes (`A2` e `B2`):** copiar o `<profile><id>native</id>` + Maven Failsafe Plugin de `A1`/`B1` antes de rodar o build nativo na VPS.
6. **Menor risco nativo:** **`B1` (`backend-reactive`)** — zero Object-Relational Mapping, zero Java Object Oriented Querying, zero Flyway, zero Java Database Connectivity.
