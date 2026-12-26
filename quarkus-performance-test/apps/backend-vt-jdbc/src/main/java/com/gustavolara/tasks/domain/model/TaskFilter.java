package com.gustavolara.tasks.domain.model;

import java.util.Objects;

public record TaskFilter(
		TaskStatus status,
		TaskPriority priority,
		String search,
		SortField sortBy,
		SortDirection sortDirection,
		int page,
		int size
) {
	public enum SortField {
		CREATED_AT,
		UPDATED_AT,
		TITLE,
		PRIORITY
	}

	public enum SortDirection {
		ASC,
		DESC
	}

	public TaskFilter {
		status = Objects.requireNonNullElse(status, TaskStatus.ALL);
		sortBy = Objects.requireNonNullElse(sortBy, SortField.CREATED_AT);
		sortDirection = Objects.requireNonNullElse(sortDirection, SortDirection.DESC);
		search = (search == null || search.isBlank()) ? null : search.trim();
		page = Math.max(0, page);
		size = Math.min(100, Math.max(1, size));
	}
}
