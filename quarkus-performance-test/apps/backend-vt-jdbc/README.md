# Tasks API (Quarkus 3.40 LTS — Hexagonal Architecture)

Backend for the Svelte 5 runes + Tailwind frontend, built with the latest LTS JVM stack and structured for Go-class concurrency and clean domain boundaries.

## Stack
- **Quarkus `3.40.2.1` (LTS)** on **JDK 25 LTS**
- **Quarkus REST (Vert.x) + `@RunOnVirtualThread`**: non-blocking HTTP server paired with Java Virtual Threads for high-concurrency I/O without reactive callback complexity
- **Hibernate ORM with Panache** (`PanacheRepositoryBase`): clean transactional CRUD & optimistic locking (`@Version`)
- **jOOQ `3.21.10`**: type-safe custom SQL queries for dynamic filtering, priority sorting, pagination, and aggregations
- **Flyway**: versioned SQL migrations (`V1__create_tasks_table.sql`, `V2__seed_initial_tasks.sql`); Hibernate is set to `validate`
- **PostgreSQL** (`quarkus-jdbc-postgresql`) in dev/prod; H2 PostgreSQL compatibility mode in `%test` so tests run without Docker
- **SmallRye OpenAPI / Swagger UI** (`/q/swagger-ui`), **Health** (`/q/health`), **Fault Tolerance** (`@Timeout`), **Micrometer + Prometheus** (`/q/metrics`), **Hibernate Validator**
- **ArchUnit `1.5.1`**: automatically enforces Hexagonal Architecture boundaries during `mvn test`

## Architecture
```text
src/main/java/com/gustavolara/tasks/
├── domain/                       Pure Java records, enums, invariants, exceptions
├── application/
│   ├── port/in/                  Use-case interfaces & commands
│   ├── port/out/                 Repository & custom query ports
│   └── service/                  Use-case orchestration (@Transactional)
└── adapter/
    ├── in/rest/                  Quarkus REST + Virtual Threads, DTOs, mappers, ProblemResponse
    └── out/persistence/
        ├── panache/              JPA entity, PanacheRepository, write/CRUD adapter
        └── jooq/                 DSLContext producer, custom SQL query/stats adapter
```

## Endpoints
| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/api/v1/tasks` | Filtered/sorted/paginated tasks (`status`, `priority`, `search`, `sortBy`, `sortDir`, `page`, `size`) |
| `GET` | `/api/v1/tasks/stats` | Aggregated counts & completion rate via jOOQ |
| `GET` | `/api/v1/tasks/{id}` | Fetch task by ID |
| `POST` | `/api/v1/tasks` | Create task (validated) |
| `PATCH` | `/api/v1/tasks/{id}` | Partial update (optimistic locking) |
| `DELETE` | `/api/v1/tasks/{id}` | Delete task |
| `GET` | `/q/swagger-ui` | Interactive OpenAPI docs |
| `GET` | `/q/health` | Liveness & readiness probes |
| `GET` | `/q/metrics` | Prometheus metrics |

## Commands
```bash
# Run unit, ArchUnit, and @QuarkusTest suite (no Docker required)
./mvnw test

# Run against PostgreSQL (override DB_URL, DB_USER, DB_PASSWORD as needed)
DB_URL=jdbc:postgresql://localhost:5432/tasks DB_USER=tasks DB_PASSWORD=tasks ./mvnw quarkus:dev

# Build GraalVM native executable (requires GraalVM 25 via `sdk use java 25.0.5.1-graal`)
./mvnw package -Dnative -DskipTests
```
