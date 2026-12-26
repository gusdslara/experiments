# Experiments

Repositório público de experimentos técnicos, comparativos de arquitetura e benchmarks.

## Experimentos

### 1. Quarkus: Virtual Threads + REST + Hibernate Panache + jOOQ vs Mutiny + Reactive PgClient

Comparativo prático no PostgreSQL 17 (50.000 linhas) entre duas arquiteturas Quarkus com mesma API e mesmos limites de pool/bulkhead:

- **Backend A (Virtual Threads / Imperativo):** Quarkus REST + Java 25 Virtual Threads + Hibernate ORM with Panache + jOOQ + JDBC Agroal + Flyway
- **Backend B (Reativo / Zero-ORM):** Quarkus REST + Vert.x Event Loop + Mutiny + Reactive PostgreSQL Client (sem Hibernate, sem JDBC, sem JTA)

Cobre micro-benchmarks, cenários reais de SaaS (scroll profundo, keyset pagination, busca GIN `pg_trgm`, carga mista, cadastro + leitura) e controle de concorrência (*race condition* no mesmo milissegundo e *lost update* humano).

- **Relatório completo:** [quarkus-virtual-threads-panache-jooq-vs-reactive-pg-client/quarkus-virtual-threads-vs-reactive-pg-client.md](./quarkus-virtual-threads-panache-jooq-vs-reactive-pg-client/quarkus-virtual-threads-vs-reactive-pg-client.md)
- **Gist público:** https://gist.github.com/gusdslara/2a8dcab8e234a4e0c1d29f0c99855260
- **Load generators (Go):** [quarkus-virtual-threads-panache-jooq-vs-reactive-pg-client/bench/](./quarkus-virtual-threads-panache-jooq-vs-reactive-pg-client/bench/)
- **Dados brutos (JSON):** [quarkus-virtual-threads-panache-jooq-vs-reactive-pg-client/results/](./quarkus-virtual-threads-panache-jooq-vs-reactive-pg-client/results/)
