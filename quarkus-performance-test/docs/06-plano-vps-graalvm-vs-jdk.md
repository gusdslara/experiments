# 06 — Plano Completo para Executar GraalVM Native Image vs OpenJDK 25 na VPS

> **Por que não finalizamos o build nativo na máquina anterior?**
> A máquina local tinha apenas **3,5 GiB de RAM** (~500 MiB livres com desktop/navegador). O `native-image` do **Oracle GraalVM 25.0.5.1** consome facilmente **2–5 GiB de RAM** na fase `[2/8] Performing analysis...` (principalmente com Hibernate/jOOQ), causando reinício/interrupção do processo. Em uma VPS com **8 a 16 GiB de RAM**, todos os builds rodam com folga em poucos minutos.

---

## 1. Requisitos Recomendados da VPS

- **CPU:** 4–8 vCPUs
- **RAM:** **8 GiB mínimo** (**16 GiB recomendado** para compilar `A1` e `B2` com Hibernate em paralelo/folga)
- **Disco:** 20 GiB livres
- **Sistema:** Linux (Ubuntu 24.04+ / Debian 13+) com `gcc`, `libc6-dev`, `zlib1g-dev`
- **Ferramentas:**
  - **OpenJDK Temurin 25 LTS** (para rodar os JARs em modo Just-in-Time)
  - **Oracle GraalVM 25 LTS** (com `native-image` para compilar Ahead-of-Time)
  - **PostgreSQL 17** com extensão `pg_trgm`
  - **Go 1.22+** (para compilar `proof/scripts/bench_matrix.go`)

```bash
# Exemplo de instalação rápida via SDKMAN + APT (Debian/Ubuntu)
sudo apt-get update && sudo apt-get install -y build-essential zlib1g-dev postgresql-17 curl jq python3
sdk install java 25.0.5.1+2-tem
sdk install java 25.0.5.1-graal
```

---

## 2. Ajustes Prévios Recomendados no Código (antes do build nativo)

1. **Adicionar `@RegisterForReflection`** em `ProblemResponse.java` nos 4 projetos (`backend`, `backend-vt-jdbc`, `backend-reactive`, `backend-reactive-panache`) para garantir serialização JSON de erros `400`/`404`/`409` no binário nativo.
2. **Copiar o `<profile><id>native</id>`** do `backend-reactive/pom.xml` para:
   - `backend-vt-jdbc/pom.xml` (**A2**)
   - `backend-reactive-panache/pom.xml` (**B2**)
3. **Corrigir `LIMIT`/`OFFSET` no `B2`** (`ReactivePanacheTaskAdapter.java`) para usar parâmetros vinculados (`?`) em vez de concatenar inteiros na string SQL, permitindo cache de prepared statements.
4. **Opcional (produção):** desligar `quarkus.swagger-ui.always-include=false` no perfil `prod`/nativo para reduzir tamanho do binário final.

---

## 3. Como Executar Toda a Bateria na VPS (10 combinações)

O script pronto está em [`../proof/scripts/run_graalvm_vs_jdk_vps.sh`](../proof/scripts/run_graalvm_vs_jdk_vps.sh).

Ele mede automaticamente, **para cada combinação**:
- **Tempo de build** (s) — no modo GraalVM Native
- **Tamanho do artefato** (MB) — binário nativo `-runner` vs diretório `quarkus-app/`
- **Cold start real** (ms) até `GET /q/health/ready` responder `200` + tempo interno do Quarkus
- **Memória RSS Idle e Pós-carga** (MB)
- **Smoke test completo:** `POST 201 → GET 200 → PATCH 200 (version == 1) → DELETE 204 → GET 404` *(validando que o corpo JSON de erro `404` serializou corretamente!)*
- **Todos os 8 cenários da Matriz 2×2** (`stats-cached-c32`, `stats-raw-c32`, `get-by-id-c32`, `keyset-c32`, `post-create-c16`, `search-offset-count-c24`, `mix-realistic-c40`, `hot-row-race-50u`)
- Salva tudo em `vps_results/` (JSONs + logs + `summary.csv`).

```bash
# 0. Clone o repositório completo (já inclui os 4 backends em apps/)
git clone https://github.com/gusdslara/experiments.git
cd experiments

# 1. Compile o gerador de carga Go
go build -o ./bench_matrix ./quarkus-performance-test/proof/scripts/bench_matrix.go

# 2. Ajuste as variáveis conforme sua VPS e execute (REPO_BACKENDS_DIR já aponta para ./quarkus-performance-test/apps)
export BENCH_BIN=$PWD/bench_matrix
export JDK_HOME="$HOME/.sdkman/candidates/java/25.0.5.1+2-tem"
export GRAAL_HOME="$HOME/.sdkman/candidates/java/25.0.5.1-graal"
export NATIVE_XMX=4g          # 6g se a VPS tiver 16 GiB RAM
export NATIVE_PARALLELISM=4   # 2 se a VPS tiver 8 GiB RAM
export DB_HOST=127.0.0.1
export DB_PORT=5432
export DB_NAME=tasks
export DB_USER=tasks
export DB_PASSWORD=tasks

chmod +x ./quarkus-performance-test/proof/scripts/run_graalvm_vs_jdk_vps.sh
./quarkus-performance-test/proof/scripts/run_graalvm_vs_jdk_vps.sh
```

> **Dica de justiça científica:** execute os binários nativos **sem `-Ob`** (mantenha `-O2` padrão do GraalVM) para não prejudicar artificialmente o throughput do modo Ahead-of-Time!

---

## 4. Tabela-Modelo para Preencher na VPS

*(Execute as 10 linhas na mesma VPS com PostgreSQL 17 e 50.000 linhas resetadas entre cada rodada.)*

| Variante | Runtime | Build (s) | Tamanho (MB) | Cold Start (ms) | RSS Idle / Carga (MB) | `stats-cached` | `stats-raw` | `get-by-id` | `keyset` | `post-create` | `search-offset` | `mix-c40` | `hot-row-race` |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **A1** (VT + Panache + jOOQ) | OpenJDK 25 (JIT) | — | — | — | — | — | — | — | — | — | — | — | — |
| **A1** (VT + Panache + jOOQ) | GraalVM 25 (AOT) | — | — | — | — | — | — | — | — | — | — | — | — |
| **A2** (VT + JDBC puro) | OpenJDK 25 (JIT) | — | — | — | — | — | — | — | — | — | — | — | — |
| **A2** (VT + JDBC puro) | GraalVM 25 (AOT) | — | — | — | — | — | — | — | — | — | — | — | — |
| **B1-par** (Uni + Pg puro) | OpenJDK 25 (JIT) | — | — | — | — | — | — | — | — | — | — | — | — |
| **B1-par** (Uni + Pg puro) | GraalVM 25 (AOT) | — | — | — | — | — | — | — | — | — | — | — | — |
| **B1-seq** (Uni + Pg puro) | OpenJDK 25 (JIT) | — | — | — | — | — | — | — | — | — | — | — | — |
| **B1-seq** (Uni + Pg puro) | GraalVM 25 (AOT) | — | — | — | — | — | — | — | — | — | — | — | — |
| **B2** (Uni + Hib. Reactive) | OpenJDK 25 (JIT) | — | — | — | — | — | — | — | — | — | — | — | — |
| **B2** (Uni + Hib. Reactive) | GraalVM 25 (AOT) | — | — | — | — | — | — | — | — | — | — | — | — |

---

## 5. Expectativa Técnica (para validar contra os números reais da VPS)

- **Onde GraalVM Native Image costuma vencer por margem enorme:** **cold start** (ordem de dezenas a centenas de milissegundos vs `5–12s` na JVM) e **RSS** (especialmente em containers pequenos, scale-to-zero e serverless).
- **Onde OpenJDK 25 (JIT) costuma empatar ou vencer:** **pico de throughput sustentado** e **latência de cauda (p99)** após warmup (pois o compilador Just-in-Time otimiza os caminhos quentes em tempo de execução e oferece garbage collectors mais sofisticados que o Serial GC da edição gratuita), além de **tempo de build muito menor** e **zero problema com reflexão**.
- **Onde A1 pode exigir trabalho extra no nativo:** **jOOQ** sem extensão Quarkus e **Flyway** com múltiplas pastas de migração (`db/migration,db/migration-pg`).
