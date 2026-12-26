package com.gustavolara.tasks.domain.model;

import java.time.Instant;
import java.util.List;

public record KeysetResult<T>(
		List<T> items,
		Instant nextCursorCreatedAt,
		Long nextCursorId,
		boolean hasMore
) {
	public KeysetResult {
		items = List.copyOf(items);
	}
}
