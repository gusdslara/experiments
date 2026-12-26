# 04 — Concorrência em SaaS e Guia Prático de Decisão

---

## 1. Os 3 Problemas de Concorrência (e como cada um foi testado)

### Problema 1 — Colisão no mesmo milissegundo (✅ Resolvido em A1, A2, B1 e B2)

5 ondas × 50 usuários simultâneos (`250` requisições `PATCH`) alterando o mesmo `id=1`.

- **A1 / B2 (Hibernate `@Version` + `flush()`):** se outra transação alterou `version`, o banco atualiza `0` linhas → `OptimisticLockException` / `StaleObjectStateException` → HTTP **`409 Conflict`**.
- **A2 / B1 (SQL puro):** `UPDATE tasks SET ..., version = version + 1 WHERE id = ? AND version = ? RETURNING ...` → `0` linhas retornadas → `ConcurrentModificationException` → HTTP **`409 Conflict`**.
- **Resultado em todas as 5 configs:** **`0` erros `500`** e versão do banco exatamente igual ao número de `200 OK`.

### Problema 2 — Aba aberta antiga / *Lost Update* humano (❌ Ainda quebra hoje!)

Quando Alice e Bob abrem a mesma tela no mesmo minuto, Alice salva primeiro e Bob salva 200ms depois:

```text
GET Alice  → 200 OK (version = 0)
GET Bob    → 200 OK (version = 0)
PATCH Alice ("Nome alterado pela Alice") → 200 OK (version = 1)
PATCH Bob   ("Nome alterado pelo Bob")   → 200 OK (version = 2)  ← sobrescreveu Alice!
Resultado final: "Nome alterado pelo Bob"  |  LOST_UPDATE = true
```

**Por que acontece:** o DTO `UpdateTaskRequest` ainda não recebe `expectedVersion` (ou header `If-Match`). Então o servidor lê a versão mais nova do banco (`v1`) na hora de salvar Bob e grava `v2` por cima do trabalho da Alice.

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
  API-->>Bob: 409 Conflict ("Alguém alterou este registro")
```

**Como corrigir (em qualquer uma das 4 variantes):**
1. Aceitar `Long expectedVersion` no `PATCH` (ou exigir `If-Match: "0"` no header HTTP).
2. Usar **a versão vinda do cliente** na cláusula `WHERE id = ? AND version = ?`.
3. No frontend Svelte, ao receber `409 Conflict` / `412 Precondition Failed`, avisar: *"Outra pessoa alterou este item enquanto você editava — deseja recarregar ou comparar?"*

### Problema 3 — Cadastro duplicado / clique duplo

| Situação | Técnica obrigatória | Por quê? |
| :--- | :--- | :--- |
| Edição de perfil, tarefa, ticket | **Optimistic Lock** (`expectedVersion` / `If-Match` → `409`) | Não trava linha enquanto o usuário pensa; bloqueia sobrescrita silenciosa |
| Saldo, estoque, contador | **`UPDATE` atômico** (`SET saldo = saldo - $1 WHERE saldo >= $1`) ou `SELECT ... FOR UPDATE` | Impede saldo negativo mesmo sob pico |
| Cadastro único (e-mail, CPF, slug) | **`CONSTRAINT UNIQUE` no PostgreSQL** + capturar SQLSTATE `23505` → `409` | Fazer `SELECT` antes do `INSERT` **não** impede race condition |
| Clique duplo / retry de rede em `POST` | Header **`Idempotency-Key`** + desabilitar botão durante envio | Evita registro ou cobrança duplicada |
| Edição estilo Google Docs / Notion | Patch por campo / CRDT / WebSocket | Só necessário para digitação simultânea ao vivo |

---

## 2. Guia de Decisão Final

1. **`A2` (Virtual Threads + SQL puro JDBC)** — melhor equilíbrio geral de **velocidade + RAM + simplicidade** (`6,7s`, `209 MB`, venceu em `GET /{id}`, `keyset`, `stats-raw` e `POST`, com código linear).
2. **`A1` (Virtual Threads + Hibernate Panache + jOOQ + Flyway)** — ideal quando o domínio tem muitas entidades/relacionamentos/migrações e o time ganha produtividade usando ORM nas escritas e jOOQ/SQL puro nas listagens quentes.
3. **`B1` (Mutiny + Reactive PgClient)** — ideal quando você **não** usa ORM e precisa de I/O não bloqueante de altíssima eficiência (gateways, streaming, webhooks, SSE/WebSocket, menor RAM `198 MB` e rejeição rápida de conflitos `593 req/s`).
4. **`B2` (Mutiny + Hibernate Reactive Panache)** — evitar por padrão: carrega quase todo o custo de ORM (`11,2s`, `253 MB`, `308 RPS` no `POST`) somado à complexidade de programação reativa (`Uni`).

### Próximas melhorias recomendadas (valem mais que trocar de framework)

1. Adicionar **`expectedVersion` / `If-Match`** no `PATCH /api/v1/tasks/{id}` e tratar `409` na UI Svelte.
2. Usar **`/api/v1/tasks/keyset`** para feeds/conversas infinitas (ganho de **7,7× a 11,2×** sobre `OFFSET`).
3. Usar **`/api/v1/tasks/stats`** com cache + **`ETag` / `If-None-Match` (`304`)** nos cards de resumo.
4. Garantir `CONSTRAINT UNIQUE` + `Idempotency-Key` em fluxos de cadastro/pagamento.
