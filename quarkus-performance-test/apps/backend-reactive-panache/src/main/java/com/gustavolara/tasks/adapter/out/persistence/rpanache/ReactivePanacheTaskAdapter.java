package com.gustavolara.tasks.adapter.out.persistence.rpanache;

import com.gustavolara.tasks.application.port.out.TaskQueryPort;
import com.gustavolara.tasks.application.port.out.TaskRepositoryPort;
import com.gustavolara.tasks.domain.model.KeysetResult;
import com.gustavolara.tasks.domain.model.PageResult;
import com.gustavolara.tasks.domain.model.Task;
import com.gustavolara.tasks.domain.model.TaskFilter;
import com.gustavolara.tasks.domain.model.TaskFilter.SortDirection;
import com.gustavolara.tasks.domain.model.TaskPriority;
import com.gustavolara.tasks.domain.model.TaskStats;
import com.gustavolara.tasks.domain.model.TaskStatus;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.hibernate.reactive.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.OptimisticLockException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import org.hibernate.reactive.mutiny.Mutiny;

/**
 * Variant B2 persistence adapter: Mutiny Event Loop + Hibernate Reactive with Panache.
 * Completes the 2x2 matrix: (VT vs Reactive) x (Hibernate Panache vs Raw SQL).
 */
@ApplicationScoped
public class ReactivePanacheTaskAdapter implements TaskRepositoryPort, TaskQueryPort {

	private static final String SQL_STATS =
			"SELECT COUNT(*) AS total, "
					+ "COUNT(*) FILTER (WHERE done = TRUE) AS completed, "
					+ "COUNT(*) FILTER (WHERE done = FALSE AND priority = 'HIGH') AS high_active "
					+ "FROM tasks";

	private final TaskReactiveRepository repository;
	private final Mutiny.SessionFactory sessionFactory;

	public ReactivePanacheTaskAdapter(
			TaskReactiveRepository repository, Mutiny.SessionFactory sessionFactory) {
		this.repository = repository;
		this.sessionFactory = sessionFactory;
	}

	@Override
	public CompletionStage<Task> insert(Task task) {
		TaskEntity entity = new TaskEntity();
		applyDomain(task, entity);
		return Panache.withTransaction(() ->
						repository.persistAndFlush(entity).map(ReactivePanacheTaskAdapter::toDomain))
				.subscribeAsCompletionStage();
	}

	@Override
	public CompletionStage<Task> update(Task task) {
		return Panache.withTransaction(() ->
						repository.findById(task.id()).flatMap(entity -> {
							if (entity == null) {
								throw new ConcurrentModificationException(
										"Task no longer exists: " + task.id());
							}
							if (entity.version != task.version()) {
								throw new ConcurrentModificationException(
										"Task was modified concurrently: " + task.id());
							}
							applyDomain(task, entity);
							return repository.flush().map(ignored -> toDomain(entity));
						}))
				.onFailure(OptimisticLockException.class)
				.transform(ex -> new ConcurrentModificationException(
						"Task was modified concurrently: " + task.id()))
				.onFailure(org.hibernate.StaleObjectStateException.class)
				.transform(ex -> new ConcurrentModificationException(
						"Task was modified concurrently: " + task.id()))
				.subscribeAsCompletionStage();
	}

	@Override
	public CompletionStage<Optional<Task>> findById(Long id) {
		return Panache.withSession(() ->
						repository.findById(id).map(entity -> Optional.ofNullable(entity).map(ReactivePanacheTaskAdapter::toDomain)))
				.subscribeAsCompletionStage();
	}

	@Override
	public CompletionStage<Boolean> deleteById(Long id) {
		return Panache.withTransaction(() -> repository.deleteById(id))
				.subscribeAsCompletionStage();
	}

	@Override
	public CompletionStage<PageResult<Task>> search(TaskFilter filter) {
		WhereClause where = buildWhere(filter.status(), filter.priority(), filter.search());
		String orderBy = buildOrderBy(filter);
		String countSql = "SELECT COUNT(*) FROM tasks" + where.sql;
		String dataSql =
				"SELECT id, title, description, done, priority, created_at, updated_at, version FROM tasks"
						+ where.sql
						+ " ORDER BY " + orderBy + ", id DESC"
						+ " LIMIT " + filter.size()
						+ " OFFSET " + (filter.page() * filter.size());

		return sessionFactory
				.withSession(session -> {
					var cq = session.createNativeQuery(countSql);
					bind(cq, where.params);
					return cq.getSingleResult().flatMap(totalObj -> {
						long total = ((Number) totalObj).longValue();
						var dq = session.createNativeQuery(dataSql);
						bind(dq, where.params);
						return dq.getResultList().map(rows -> {
							List<Task> items = new ArrayList<>(rows.size());
							for (Object r : rows) {
								items.add(mapNativeRow((Object[]) r));
							}
							return PageResult.of(items, total, filter.page(), filter.size());
						});
					});
				})
				.subscribeAsCompletionStage();
	}

	@Override
	public CompletionStage<KeysetResult<Task>> searchKeyset(
			TaskStatus status,
			TaskPriority priority,
			String search,
			Instant cursorCreatedAt,
			Long cursorId,
			int size) {
		WhereClause where = buildWhere(status != null ? status : TaskStatus.ALL, priority, search);
		List<Object> params = new ArrayList<>(where.params);
		StringBuilder sqlWhere = new StringBuilder(where.sql);

		if (cursorCreatedAt != null && cursorId != null) {
			int tsIdx = params.size() + 1;
			int idIdx = params.size() + 2;
			params.add(cursorCreatedAt.atOffset(ZoneOffset.UTC));
			params.add(cursorId);
			sqlWhere.append(sqlWhere.isEmpty() ? " WHERE " : " AND ")
					.append("(created_at, id) < (?")
					.append(tsIdx)
					.append(", ?")
					.append(idIdx)
					.append(")");
		}

		String sql =
				"SELECT id, title, description, done, priority, created_at, updated_at, version FROM tasks"
						+ sqlWhere
						+ " ORDER BY created_at DESC, id DESC LIMIT " + (size + 1);

		return sessionFactory
				.withSession(session -> {
					var q = session.createNativeQuery(sql);
					bind(q, params);
					return q.getResultList().map(rows -> {
						List<Task> fetched = new ArrayList<>(rows.size());
						for (Object r : rows) {
							fetched.add(mapNativeRow((Object[]) r));
						}
						boolean hasMore = fetched.size() > size;
						List<Task> items = hasMore ? fetched.subList(0, size) : fetched;
						Task last = items.isEmpty() ? null : items.getLast();
						return new KeysetResult<>(
								items,
								hasMore && last != null ? last.createdAt() : null,
								hasMore && last != null ? last.id() : null,
								hasMore);
					});
				})
				.subscribeAsCompletionStage();
	}

	@Override
	public CompletionStage<TaskStats> aggregateStats() {
		return sessionFactory
				.withSession(session ->
						session.createNativeQuery(SQL_STATS)
								.getSingleResult()
								.map(rowObj -> {
									Object[] row = (Object[]) rowObj;
									return TaskStats.of(
											((Number) row[0]).longValue(),
											((Number) row[1]).longValue(),
											((Number) row[2]).longValue());
								}))
				.subscribeAsCompletionStage();
	}

	private record WhereClause(String sql, List<Object> params) {}

	private static void bind(Mutiny.SelectionQuery<?> q, List<Object> params) {
		for (int i = 0; i < params.size(); i++) {
			q.setParameter(i + 1, params.get(i));
		}
	}

	private static WhereClause buildWhere(TaskStatus status, TaskPriority priority, String search) {
		List<String> clauses = new ArrayList<>();
		List<Object> params = new ArrayList<>();

		if (status == TaskStatus.ACTIVE) {
			clauses.add("done = FALSE");
		} else if (status == TaskStatus.DONE) {
			clauses.add("done = TRUE");
		}
		if (priority != null) {
			params.add(priority.name());
			clauses.add("priority = ?" + params.size());
		}
		if (search != null && !search.isBlank()) {
			params.add("%" + search.trim().toLowerCase(Locale.ROOT) + "%");
			int idx = params.size();
			clauses.add("(LOWER(title) LIKE ?" + idx + " OR LOWER(COALESCE(description, '')) LIKE ?" + idx + ")");
		}
		String sql = clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses);
		return new WhereClause(sql, params);
	}

	private static String buildOrderBy(TaskFilter filter) {
		String dir = filter.sortDirection() == SortDirection.ASC ? "ASC" : "DESC";
		return switch (filter.sortBy()) {
			case TITLE -> "LOWER(title) " + dir;
			case UPDATED_AT -> "updated_at " + dir;
			case PRIORITY ->
					"(CASE priority WHEN 'HIGH' THEN 3 WHEN 'MEDIUM' THEN 2 ELSE 1 END) " + dir;
			case CREATED_AT -> "created_at " + dir;
		};
	}

	private static void applyDomain(Task task, TaskEntity entity) {
		entity.title = task.title();
		entity.description = task.description();
		entity.done = task.done();
		entity.priority = task.priority();
		entity.createdAt = task.createdAt();
		entity.updatedAt = task.updatedAt();
	}

	private static Task toDomain(TaskEntity e) {
		return new Task(e.id, e.title, e.description, e.done, e.priority, e.createdAt, e.updatedAt, e.version);
	}

	private static Task mapNativeRow(Object[] r) {
		Instant createdAt = toInstant(r[5]);
		Instant updatedAt = toInstant(r[6]);
		return new Task(
				((Number) r[0]).longValue(),
				(String) r[1],
				(String) r[2],
				Boolean.TRUE.equals(r[3]),
				TaskPriority.valueOf((String) r[4]),
				createdAt,
				updatedAt,
				((Number) r[7]).longValue());
	}

	private static Instant toInstant(Object o) {
		if (o instanceof Instant i) return i;
		if (o instanceof OffsetDateTime odt) return odt.toInstant();
		if (o instanceof java.sql.Timestamp ts) return ts.toInstant();
		return Instant.parse(o.toString());
	}
}