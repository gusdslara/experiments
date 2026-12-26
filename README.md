# Experiments

Repositório público de experimentos técnicos, comparativos de arquitetura e benchmarks.

## Experimentos

### 1. Quarkus 2×2 Matrix: Virtual Threads vs Mutiny Reactive × Hibernate Panache vs SQL Puro

Comparação **justa** no PostgreSQL 17 (50.000 linhas) isolando a **camada de endpoint (HTTP)** da **camada de banco (ORM vs SQL puro)**:

- **A1:** Virtual Threads + Hibernate Panache + jOOQ + JTA + JDBC
- **A2:** Virtual Threads + **SQL puro JDBC** (sem ORM, sem JTA)
- **B1-par / B1-seq:** Event Loop (`Uni`) + **SQL puro Reactive PgClient** (sem ORM, sem JTA)
- **B2:** Event Loop (`Uni`) + **Hibernate Reactive Panache**

**Achado principal:** quase toda a diferença de startup (~2×), RAM (−22%) e RPS (~1,6–2,1×) veio de **ORM/Hibernate/JTA vs SQL puro**, e **não** de Virtual Threads vs Reativo. Com SQL puro, **A2 (VT + JDBC)** e **B1 (Reativo + PgClient)** ficam muito próximos.

- **Relatório completo:** [quarkus-virtual-threads-panache-jooq-vs-reactive-pg-client/quarkus-virtual-threads-vs-reactive-pg-client.md](./quarkus-virtual-threads-panache-jooq-vs-reactive-pg-client/quarkus-virtual-threads-vs-reactive-pg-client.md)
- **Gist público:** https://gist.github.com/gusdslara/2a8dcab8e234a4e0c1d29f0c99855260
- **Load generators (Go):** [quarkus-virtual-threads-panache-jooq-vs-reactive-pg-client/bench/](./quarkus-virtual-threads-panache-jooq-vs-reactive-pg-client/bench/)
- **Dados brutos (JSON):** [quarkus-virtual-threads-panache-jooq-vs-reactive-pg-client/results/](./quarkus-virtual-threads-panache-jooq-vs-reactive-pg-client/results/)
