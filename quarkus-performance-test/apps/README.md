# Código-Fonte do Experimento (`apps/`)

Todos os 4 backends Quarkus (`3.40.2.1`, Java 25) e o frontend Svelte 5 Runes + Tailwind v4 usados neste experimento, sem diretórios de build (`target/`, `node_modules/`, `.svelte-kit/`).

| Pasta | Variante | Porta | Stack completa (sem abreviações) |
| :--- | :---: | :---: | :--- |
| [`backend/`](./backend/) | **A1** | `8080` | Quarkus Representational State Transfer + Java Virtual Threads + Hibernate Object-Relational Mapping com Panache + Java Object Oriented Querying (`jOOQ`) + PostgreSQL Java Database Connectivity (Agroal) + Jakarta Transactions (Narayana) + Flyway |
| [`backend-vt-jdbc/`](./backend-vt-jdbc/) | **A2** | `8082` | Quarkus Representational State Transfer + Java Virtual Threads + Java Database Connectivity puro (`PreparedStatement`, transações desabilitadas) + Agroal |
| [`backend-reactive/`](./backend-reactive/) | **B1** | `8081` | Quarkus Representational State Transfer + Eclipse Vert.x Event Loop + SmallRye Mutiny (`Uni`) + Eclipse Vert.x Reactive PostgreSQL Client (flag `tasks.search.parallel`) |
| [`backend-reactive-panache/`](./backend-reactive-panache/) | **B2** | `8083` | Quarkus Representational State Transfer + Eclipse Vert.x Event Loop + SmallRye Mutiny (`Uni`) + Hibernate Reactive com Panache + Eclipse Vert.x Reactive PostgreSQL Client |
| [`frontend-svelte/`](./frontend-svelte/) | UI | `5173` | Svelte 5 (Runes) + SvelteKit + Tailwind CSS v4 + TypeScript |

> Para executar o benchmark **OpenJDK 25 vs Oracle GraalVM 25 Native Image** na VPS a partir desta pasta, siga [`../docs/06-plano-vps-graalvm-vs-jdk.md`](../docs/06-plano-vps-graalvm-vs-jdk.md).
