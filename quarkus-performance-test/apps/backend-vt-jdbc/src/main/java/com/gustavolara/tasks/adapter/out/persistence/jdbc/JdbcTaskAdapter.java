package com.gustavolara.tasks.adapter.out.persistence.jdbc;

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
import jakarta.enterprise.context.ApplicationScoped;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javax.sql.DataSource;

/**
 * Variant A2 persistence adapter: Virtual Threads + raw JDBC PreparedStatement.
 * Exact same SQL as Variant B1 (PgClient), isolating HTTP/driver from ORM/JTA overhead.
 */
@ApplicationScoped
public class JdbcTaskAdapter implements TaskRepositoryPort, TaskQueryPort {

	private static final String COLUMNS =
			"id, title, description, done, priority, created_at, updated_at, version";

	private static final String SQL_INSERT =
			"INSERT INTO tasks (title, description, done, priority, created_at, updated_at, version) "
					+ "VALUES (?, ?, ?, ?, ?, ?, 0) RETURNING "
					+ COLUMNS;

	private static final String SQL_UPDATE =
			"UPDATE tasks SET title = ?, description = ?, done = ?, priority = ?, "
					+ "updated_at = ?, version = version + 1 "
					+ "WHERE id = ? AND version = ? RETURNING "
					+ COLUMNS;

	private static final String SQL_FIND_BY_ID =
			"SELECT " + COLUMNS + " FROM tasks WHERE id = ?";

	private static final String SQL_DELETE_BY_ID =
			"DELETE FROM tasks WHERE id = ?";

	private static final String SQL_STATS =
			"SELECT COUNT(*) AS total, "
					+ "COUNT(*) FILTER (WHERE done = TRUE) AS completed, "
					+ "COUNT(*) FILTER (WHERE done = FALSE AND priority = 'HIGH') AS high_active "
					+ "FROM tasks";

	private final DataSource dataSource;

	public JdbcTaskAdapter(DataSource dataSource) {
		this.dataSource = dataSource;
	}

	@Override
	public Task save(Task task) {
		if (task.id() == null) {
			try (Connection conn = dataSource.getConnection();
					PreparedStatement ps = conn.prepareStatement(SQL_INSERT)) {
				ps.setString(1, task.title());
				ps.setString(2, task.description());
				ps.setBoolean(3, task.done());
				ps.setString(4, task.priority().name());
				ps.setObject(5, task.createdAt().atOffset(ZoneOffset.UTC));
				ps.setObject(6, task.updatedAt().atOffset(ZoneOffset.UTC));
				try (ResultSet rs = ps.executeQuery()) {
					rs.next();
					return mapRow(rs);
				}
			} catch (SQLException e) {
				throw new RuntimeException("Failed to insert task", e);
			}
		}
		try (Connection conn = dataSource.getConnection();
				PreparedStatement ps = conn.prepareStatement(SQL_UPDATE)) {
			ps.setString(1, task.title());
			ps.setString(2, task.description());
			ps.setBoolean(3, task.done());
			ps.setString(4, task.priority().name());
			ps.setObject(5, task.updatedAt().atOffset(ZoneOffset.UTC));
			ps.setLong(6, task.id());
			ps.setLong(7, task.version());
			try (ResultSet rs = ps.executeQuery()) {
				if (!rs.next()) {
					throw new ConcurrentModificationException(
							"Task was modified concurrently or no longer exists: " + task.id());
				}
				return mapRow(rs);
			}
		} catch (SQLException e) {
			throw new RuntimeException("Failed to update task " + task.id(), e);
		}
	}

	@Override
	public Optional<Task> findById(Long id) {
		try (Connection conn = dataSource.getConnection();
				PreparedStatement ps = conn.prepareStatement(SQL_FIND_BY_ID)) {
			ps.setLong(1, id);
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
			}
		} catch (SQLException e) {
			throw new RuntimeException("Failed to find task " + id, e);
		}
	}

	@Override
	public boolean deleteById(Long id) {
		try (Connection conn = dataSource.getConnection();
				PreparedStatement ps = conn.prepareStatement(SQL_DELETE_BY_ID)) {
			ps.setLong(1, id);
			return ps.executeUpdate() > 0;
		} catch (SQLException e) {
			throw new RuntimeException("Failed to delete task " + id, e);
		}
	}

	@Override
	public PageResult<Task> search(TaskFilter filter) {
		WhereClause where = buildWhere(filter.status(), filter.priority(), filter.search());
		String orderBy = buildOrderBy(filter);
		String countSql = "SELECT COUNT(*) AS cnt FROM tasks" + where.sql;
		String dataSql = "SELECT " + COLUMNS + " FROM tasks" + where.sql
				+ " ORDER BY " + orderBy + ", id DESC LIMIT ? OFFSET ?";

		try (Connection conn = dataSource.getConnection()) {
			long total;
			try (PreparedStatement ps = conn.prepareStatement(countSql)) {
				bindParams(ps, where.params);
				try (ResultSet rs = ps.executeQuery()) {
					rs.next();
					total = rs.getLong(1);
				}
			}

			List<Task> items = new ArrayList<>();
			try (PreparedStatement ps = conn.prepareStatement(dataSql)) {
				int idx = bindParams(ps, where.params);
				ps.setInt(idx++, filter.size());
				ps.setInt(idx, filter.page() * filter.size());
				try (ResultSet rs = ps.executeQuery()) {
					while (rs.next()) {
						items.add(mapRow(rs));
					}
				}
			}
			return PageResult.of(items, total, filter.page(), filter.size());
		} catch (SQLException e) {
			throw new RuntimeException("Failed to search tasks", e);
		}
	}

	@Override
	public KeysetResult<Task> searchKeyset(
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
			params.add(cursorCreatedAt.atOffset(ZoneOffset.UTC));
			params.add(cursorId);
			sqlWhere.append(sqlWhere.isEmpty() ? " WHERE " : " AND ")
					.append("(created_at, id) < (?, ?)");
		}

		params.add(size + 1);
		String sql = "SELECT " + COLUMNS + " FROM tasks" + sqlWhere
				+ " ORDER BY created_at DESC, id DESC LIMIT ?";

		try (Connection conn = dataSource.getConnection();
				PreparedStatement ps = conn.prepareStatement(sql)) {
			bindParams(ps, params);
			List<Task> fetched = new ArrayList<>();
			try (ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					fetched.add(mapRow(rs));
				}
			}
			boolean hasMore = fetched.size() > size;
			List<Task> items = hasMore ? fetched.subList(0, size) : fetched;
			Task last = items.isEmpty() ? null : items.getLast();
			return new KeysetResult<>(
					items,
					hasMore && last != null ? last.createdAt() : null,
					hasMore && last != null ? last.id() : null,
					hasMore);
		} catch (SQLException e) {
			throw new RuntimeException("Failed to run keyset search", e);
		}
	}

	@Override
	public TaskStats aggregateStats() {
		try (Connection conn = dataSource.getConnection();
				PreparedStatement ps = conn.prepareStatement(SQL_STATS);
				ResultSet rs = ps.executeQuery()) {
			rs.next();
			return TaskStats.of(
					rs.getLong("total"),
					rs.getLong("completed"),
					rs.getLong("high_active"));
		} catch (SQLException e) {
			throw new RuntimeException("Failed to aggregate stats", e);
		}
	}

	private record WhereClause(String sql, List<Object> params) {}

	private static int bindParams(PreparedStatement ps, List<Object> params) throws SQLException {
		int idx = 1;
		for (Object p : params) {
			ps.setObject(idx++, p);
		}
		return idx;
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
			clauses.add("priority = ?");
		}
		if (search != null && !search.isBlank()) {
			params.add("%" + search.trim().toLowerCase(Locale.ROOT) + "%");
			params.add("%" + search.trim().toLowerCase(Locale.ROOT) + "%");
			clauses.add("(LOWER(title) LIKE ? OR LOWER(COALESCE(description, '')) LIKE ?)");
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

	private static Task mapRow(ResultSet rs) throws SQLException {
		OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
		OffsetDateTime updatedAt = rs.getObject("updated_at", OffsetDateTime.class);
		return new Task(
				rs.getLong("id"),
				rs.getString("title"),
				rs.getString("description"),
				rs.getBoolean("done"),
				TaskPriority.valueOf(rs.getString("priority")),
				createdAt.toInstant(),
				updatedAt.toInstant(),
				rs.getLong("version"));
	}
}