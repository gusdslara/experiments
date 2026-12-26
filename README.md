# Experiments

Repositório público de experimentos técnicos, comparativos de arquitetura e benchmarks reproduzíveis.

Cada experimento separa claramente **apresentação principal**, **documentação detalhada** e **arquivos de prova** (scripts, JSONs e logs brutos).

---

## Experimentos

### [`quarkus-performance-test/`](./quarkus-performance-test/) — Quarkus: Virtual Threads vs Reativo × Hibernate Panache vs SQL Puro

Comparativo prático no **PostgreSQL 17 (50.000 linhas)** isolando a **camada de endpoint (HTTP)** da **camada de banco (ORM vs SQL puro)**, além de cenários reais de SaaS e controle de concorrência (*race condition* com 50 usuários simultâneos e *lost update* humano).

| Camada | Onde encontrar |
| :--- | :--- |
| **Apresentação principal** *(comece aqui)* | [quarkus-performance-test/README.md](./quarkus-performance-test/README.md) |
| **Gist público (versão leitura rápida)** | https://gist.github.com/gusdslara/2a8dcab8e234a4e0c1d29f0c99855260 |
| **Código-fonte (`apps/`: 4 backends + Svelte)** | [quarkus-performance-test/apps/](./quarkus-performance-test/apps/) |
| **Documentação detalhada (`docs/`)** | [quarkus-performance-test/docs/](./quarkus-performance-test/docs/) |
| **Provas brutas (`proof/`: scripts, JSONs e logs)** | [quarkus-performance-test/proof/](./quarkus-performance-test/proof/) |

> **Conclusão em 1 frase:** quase toda a diferença de startup (~2×), RAM (−22%) e RPS (~1,6–2,1×) veio de **ORM/Hibernate vs SQL puro**, e **não** de Virtual Threads vs Reativo (`Uni`). Com SQL puro, **Virtual Threads + JDBC (`A2`)** entregou desempenho equivalente ou superior ao **Reativo + PgClient (`B1`)** com código linear mais simples.
