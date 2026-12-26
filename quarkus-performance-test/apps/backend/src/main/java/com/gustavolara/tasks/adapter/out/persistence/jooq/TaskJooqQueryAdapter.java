package com.gustavolara.tasks.adapter.out.persistence.jooq;

import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.lower;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.table;
import static org.jooq.impl.DSL.when;

import com.gustavolara.tasks.application.port.out.TaskQueryPort;
import com.gustavolara.tasks.domain.model.KeysetResult;
import com.gustavolara.tasks.domain.model.PageResult;
import com.gustavolara.tasks.domain.model.Task;
import com.gustavolara.tasks.domain.model.TaskFilter;
import com.gustavolara.tasks.domain.model.TaskFilter.SortDirection;
import com.gustavolara.tasks.domain.model.TaskPriority;
import com.gustavolara.tasks.domain.model.TaskStats;
import com.gustavolara.tasks.domain.model.TaskStatus;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.OrderField;
import org.jooq.Record;
import org.jooq.Record3;
import org.jooq.Table;

/**
 * Type-safe custom SQL queries powered by jOOQ for dynamic filtering,
 * custom priority ordering, pagination, and aggregation metrics.
 */
@ApplicationScoped
public class TaskJooqQueryAdapter implements TaskQueryPort {

	private static final Table<?> TASKS = table("tasks");
	private static final Field<Long> ID = field("id", Long.class);
	private static final Field<String> TITLE = field("title", String.class);
	private static final Field<String> DESCRIPTION = field("description", String.class);
	private static final Field<Boolean> DONE = field("done", Boolean.class);
	private static final Field<String> PRIORITY = field("priority", String.class);
	private static final Field<OffsetDateTime> CREATED_AT = field("created_at", OffsetDateTime.class);
	private static final Field<OffsetDateTime> UPDATED_AT = field("updated_at", OffsetDateTime.class);
	private static final Field<Long> VERSION = field("version", Long.class);

	private final DSLContext dsl;

	public TaskJooqQueryAdapter(DSLContext dsl) {
		this.dsl = dsl;
	}

	@Override
	public PageResult<Task> search(TaskFilter filter) {
		Condition condition = buildCondition(filter);

		Long total = dsl.selectCount()
				.from(TASKS)
				.where(condition)
				.fetchOne(0, Long.class);
		long totalCount = total != null ? total : 0L;

		OrderField<?> order = buildOrder(filter);
		int offset = filter.page() * filter.size();

		List<Task> items = dsl.select(ID, TITLE, DESCRIPTION, DONE, PRIORITY, CREATED_AT, UPDATED_AT, VERSION)
				.from(TASKS)
				.where(condition)
				.orderBy(order, ID.desc())
				.limit(filter.size())
				.offset(offset)
				.fetch(TaskJooqQueryAdapter::mapRecord);

		return PageResult.of(items, totalCount, filter.page(), filter.size());
	}

	@Override
	public KeysetResult<Task> searchKeyset(
			TaskStatus status,
			TaskPriority priority,
			String search,
			Instant cursorCreatedAt,
			Long cursorId,
			int size) {
		Condition condition = buildCondition(
				status != null ? status : TaskStatus.ALL, priority, search);

		if (cursorCreatedAt != null && cursorId != null) {
			OffsetDateTime cursorTs = cursorCreatedAt.atOffset(ZoneOffset.UTC);
			condition = condition.and(
					CREATED_AT.lt(cursorTs).or(CREATED_AT.eq(cursorTs).and(ID.lt(cursorId))));
		}

		List<Task> fetched = dsl
				.select(ID, TITLE, DESCRIPTION, DONE, PRIORITY, CREATED_AT, UPDATED_AT, VERSION)
				.from(TASKS)
				.where(condition)
				.orderBy(CREATED_AT.desc(), ID.desc())
				.limit(size + 1)
				.fetch(TaskJooqQueryAdapter::mapRecord);

		boolean hasMore = fetched.size() > size;
		List<Task> items = hasMore ? fetched.subList(0, size) : fetched;
		Task last = items.isEmpty() ? null : items.getLast();
		return new KeysetResult<>(
				items,
				hasMore && last != null ? last.createdAt() : null,
				hasMore && last != null ? last.id() : null,
				hasMore);
	}

	@Override
	public TaskStats aggregateStats() {
		Field<Integer> totalField = count();
		Field<Integer> completedField = count().filterWhere(DONE.isTrue());
		Field<Integer> highActiveField = count()
				.filterWhere(DONE.isFalse().and(PRIORITY.eq(TaskPriority.HIGH.name())));

		Record3<Integer, Integer, Integer> row = dsl
				.select(totalField, completedField, highActiveField)
				.from(TASKS)
				.fetchOne();

		if (row == null) {
			return TaskStats.of(0L, 0L, 0L);
		}
		long total = row.value1() != null ? row.value1().longValue() : 0L;
		long completed = row.value2() != null ? row.value2().longValue() : 0L;
		long highActive = row.value3() != null ? row.value3().longValue() : 0L;
		return TaskStats.of(total, completed, highActive);
	}

	private static Condition buildCondition(TaskFilter filter) {
		return buildCondition(filter.status(), filter.priority(), filter.search());
	}

	private static Condition buildCondition(TaskStatus status, TaskPriority priority, String search) {
		Condition condition = noCondition();

		if (status == TaskStatus.ACTIVE) {
			condition = condition.and(DONE.isFalse());
		} else if (status == TaskStatus.DONE) {
			condition = condition.and(DONE.isTrue());
		}

		if (priority != null) {
			condition = condition.and(PRIORITY.eq(priority.name()));
		}

		if (search != null && !search.isBlank()) {
			String pattern = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
			condition = condition.and(
					lower(TITLE).like(pattern)
							.or(lower(coalesce(DESCRIPTION, "")).like(pattern)));
		}

		return condition;
	}

	private static OrderField<?> buildOrder(TaskFilter filter) {
		boolean asc = filter.sortDirection() == SortDirection.ASC;
		return switch (filter.sortBy()) {
			case TITLE -> asc ? lower(TITLE).asc() : lower(TITLE).desc();
			case UPDATED_AT -> asc ? UPDATED_AT.asc() : UPDATED_AT.desc();
			case PRIORITY -> {
				Field<Integer> rank = when(PRIORITY.eq(TaskPriority.HIGH.name()), 3)
						.when(PRIORITY.eq(TaskPriority.MEDIUM.name()), 2)
						.otherwise(1);
				yield asc ? rank.asc() : rank.desc();
			}
			case CREATED_AT -> asc ? CREATED_AT.asc() : CREATED_AT.desc();
		};
	}

	private static Task mapRecord(Record record) {
		return new Task(
				record.get(ID),
				record.get(TITLE),
				record.get(DESCRIPTION),
				Boolean.TRUE.equals(record.get(DONE)),
				TaskPriority.valueOf(record.get(PRIORITY)),
				record.get(CREATED_AT).toInstant(),
				record.get(UPDATED_AT).toInstant(),
				record.get(VERSION)
		);
	}
}
