# Experiments

Repositório público de experimentos técnicos e benchmarks.

## Experimentos

### 1. Quarkus A (Virtual Threads + Panache + jOOQ) vs Quarkus B (Mutiny + Reactive PgClient)

Comparativo prático no PostgreSQL 17 (50.000 linhas) cobrindo micro-benchmarks, cenários reais de SaaS (scroll profundo, keyset, busca GIN `pg_trgm`, carga mista, cadastro + leitura) e controle de concorrência (race condition no mesmo milissegundo e *lost update* humano).

- **Relatório completo:** [quarkus-a-vs-b/relatorio_quarkus_a_vs_b.md](./quarkus-a-vs-b/relatorio_quarkus_a_vs_b.md)
- **Gist público:** https://gist.github.com/gusdslara/2a8dcab8e234a4e0c1d29f0c99855260
- **Load generators (Go):** [quarkus-a-vs-b/bench/](./quarkus-a-vs-b/bench/)
- **Dados brutos (JSON):** [quarkus-a-vs-b/results/](./quarkus-a-vs-b/results/)
