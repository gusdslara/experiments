package com.gustavolara.tasks.adapter.out.persistence.pg;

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
import io.smallrye.mutiny.Uni;
import io.vertx.mutiny.sqlclient.Pool;
import io.vertx.mutiny.sqlclient.Row;
import io.vertx.mutiny.sqlclient.RowSet;
import io.vertx.mutiny.sqlclient.Tuple;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Backend B persistence adapter: 100% non-blocking Vert.x Reactive PostgreSQL Client.
 * Zero Hibernate ORM, zero JDBC, zero jOOQ — closest JVM equivalent to Go's pgxpool.
 */
@ApplicationScoped
public class PgTaskAdapter implements TaskRepositoryPort, TaskQueryPort {

	private static final String COLUMNS =
			"id, title, description, done, priority, created_at, updated_at, version";

	private static final String SQL_INSERT =
			"INSERT INTO tasks (title, description, done, priority, created_at, updated_at, version) "
					+ "VALUES ($1, $2, $3, $4, $5, $6, 0) RETURNING "
					+ COLUMNS;

	private static final String SQL_UPDATE =
			"UPDATE tasks SET title = $1, description = $2, done = $3, priority = $4, "
					+ "updated_at = $5, version = version + 1 "
					+ "WHERE id = $6 AND version = $7 RETURNING "
					+ COLUMNS;

	private static final String SQL_FIND_BY_ID =
			"SELECT " + COLUMNS + " FROM tasks WHERE id = $1";

	private static final String SQL_DELETE_BY_ID =
			"DELETE FROM tasks WHERE id = $1";

	private static final String SQL_STATS =
			"SELECT COUNT(*) AS total, "
					+ "COUNT(*) FILTER (WHERE done = TRUE) AS completed, "
					+ "COUNT(*) FILTER (WHERE done = FALSE AND priority = 'HIGH') AS high_active "
					+ "FROM tasks";

	private final Pool client;
	private final boolean parallelSearch;

	public PgTaskAdapter(
			Pool client,
			@ConfigProperty(name = "tasks.search.parallel", defaultValue = "true")
					boolean parallelSearch) {
		this.client = client;
		this.parallelSearch = parallelSearch;
	}

	@Override
	public CompletionStage<Task> insert(Task task) {
		Tuple params = Tuple.tuple()
				.addString(task.title())
				.addString(task.description())
				.addBoolean(task.done())
				.addString(task.priority().name())
				.addOffsetDateTime(task.createdAt().atOffset(ZoneOffset.UTC))
				.addOffsetDateTime(task.updatedAt().atOffset(ZoneOffset.UTC));
		return client
				.preparedQuery(SQL_INSERT)
				.execute(params)
				.map(PgTaskAdapter::firstRowToTask)
				.subscribeAsCompletionStage();
	}

	@Override
	public CompletionStage<Task> update(Task task) {
		Tuple params = Tuple.tuple()
				.addString(task.title())
				.addString(task.description())
				.addBoolean(task.done())
				.addString(task.priority().name())
				.addOffsetDateTime(task.updatedAt().atOffset(ZoneOffset.UTC))
				.addLong(task.id())
				.addLong(task.version());
		return client
				.preparedQuery(SQL_UPDATE)
				.execute(params)
				.map(rows -> {
					var it = rows.iterator();
					if (!it.hasNext()) {
						throw new ConcurrentModificationException(
								"Task was modified concurrently or no longer exists: " + task.id());
					}
					return mapRow(it.next());
				})
				.subscribeAsCompletionStage();
	}

	@Override
	public CompletionStage<Optional<Task>> findById(Long id) {
		return client
				.preparedQuery(SQL_FIND_BY_ID)
				.execute(Tuple.of(id))
				.map(rows -> {
					var it = rows.iterator();
					return it.hasNext() ? Optional.of(mapRow(it.next())) : Optional.<Task>empty();
				})
				.subscribeAsCompletionStage();
	}

	@Override
	public CompletionStage<Boolean> deleteById(Long id) {
		return client
				.preparedQuery(SQL_DELETE_BY_ID)
				.execute(Tuple.of(id))
				.map(rows -> rows.rowCount() > 0)
				.subscribeAsCompletionStage();
	}

	@Override
	public CompletionStage<PageResult<Task>> search(TaskFilter filter) {
		WhereClause where = buildWhere(filter.status(), filter.priority(), filter.search());
		String orderBy = buildOrderBy(filter);

		String countSql = "SELECT COUNT(*) AS cnt FROM tasks" + where.sql;
		int limitIdx = where.params.size() + 1;
		int offsetIdx = where.params.size() + 2;
		String dataSql = "SELECT " + COLUMNS + " FROM tasks" + where.sql
				+ " ORDER BY " + orderBy + ", id DESC"
				+ " LIMIT $" + limitIdx + " OFFSET $" + offsetIdx;

		Tuple countTuple = Tuple.from(where.params);
		List<Object> dataParams = new ArrayList<>(where.params);
		dataParams.add(filter.size());
		dataParams.add(filter.page() * filter.size());
		Tuple dataTuple = Tuple.from(dataParams);

		Uni<Long> countUni = client
				.preparedQuery(countSql)
				.execute(countTuple)
				.map(rows -> rows.iterator().next().getLong("cnt"));

		Uni<List<Task>> itemsUni = client
				.preparedQuery(dataSql)
				.execute(dataTuple)
				.map(PgTaskAdapter::rowsToList);

		if (parallelSearch) {
			// Execute COUNT and SELECT concurrently over the non-blocking pool
			return Uni.combine()
					.all()
					.unis(countUni, itemsUni)
					.with((total, items) -> PageResult.of(items, total, filter.page(), filter.size()))
					.subscribeAsCompletionStage();
		}
		// Sequential execution (1 connection at a time, avoids doubling pool contention)
		return countUni
				.flatMap(total -> itemsUni.map(items -> PageResult.of(items, total, filter.page(), filter.size())))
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
		WhereClause where = buildWhere(
				status != null ? status : TaskStatus.ALL, priority, search);
		List<Object> params = new ArrayList<>(where.params);
		StringBuilder sqlWhere = new StringBuilder(where.sql);

		if (cursorCreatedAt != null && cursorId != null) {
			int tsIdx = params.size() + 1;
			int idIdx = params.size() + 2;
			params.add(cursorCreatedAt.atOffset(ZoneOffset.UTC));
			params.add(cursorId);
			sqlWhere.append(sqlWhere.isEmpty() ? " WHERE " : " AND ")
					.append("(created_at, id) < ($")
					.append(tsIdx)
					.append(", $")
					.append(idIdx)
					.append(")");
		}

		int limitIdx = params.size() + 1;
		params.add(size + 1);
		String sql = "SELECT " + COLUMNS + " FROM tasks" + sqlWhere
				+ " ORDER BY created_at DESC, id DESC LIMIT $" + limitIdx;

		return client
				.preparedQuery(sql)
				.execute(Tuple.from(params))
				.map(rows -> {
					List<Task> fetched = rowsToList(rows);
					boolean hasMore = fetched.size() > size;
					List<Task> items = hasMore ? fetched.subList(0, size) : fetched;
					Task last = items.isEmpty() ? null : items.getLast();
					return new KeysetResult<>(
							items,
							hasMore && last != null ? last.createdAt() : null,
							hasMore && last != null ? last.id() : null,
							hasMore);
				})
				.subscribeAsCompletionStage();
	}

	@Override
	public CompletionStage<TaskStats> aggregateStats() {
		return client
				.preparedQuery(SQL_STATS)
				.execute()
				.map(rows -> {
					Row row = rows.iterator().next();
					return TaskStats.of(
							row.getLong("total"),
							row.getLong("completed"),
							row.getLong("high_active"));
				})
				.subscribeAsCompletionStage();
	}

	private record WhereClause(String sql, List<Object> params) {}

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
			clauses.add("priority = $" + params.size());
		}

		if (search != null && !search.isBlank()) {
			params.add("%" + search.trim().toLowerCase(Locale.ROOT) + "%");
			int idx = params.size();
			clauses.add("(LOWER(title) LIKE $" + idx + " OR LOWER(COALESCE(description, '')) LIKE $" + idx + ")");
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

	private static Task firstRowToTask(RowSet<Row> rows) {
		return mapRow(rows.iterator().next());
	}

	private static List<Task> rowsToList(RowSet<Row> rows) {
		List<Task> result = new ArrayList<>(rows.size());
		for (Row row : rows) {
			result.add(mapRow(row));
		}
		return result;
	}

	private static Task mapRow(Row row) {
		OffsetDateTime createdAt = row.getOffsetDateTime("created_at");
		OffsetDateTime updatedAt = row.getOffsetDateTime("updated_at");
		return new Task(
				row.getLong("id"),
				row.getString("title"),
				row.getString("description"),
				Boolean.TRUE.equals(row.getBoolean("done")),
				TaskPriority.valueOf(row.getString("priority")),
				createdAt.toInstant(),
				updatedAt.toInstant(),
				row.getLong("version"));
	}
}
