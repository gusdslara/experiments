package com.gustavolara.tasks.adapter.in.rest.dto;

import java.time.Instant;
import java.util.List;

public record KeysetResponse<T>(
		List<T> items,
		Instant nextCursorCreatedAt,
		Long nextCursorId,
		boolean hasMore
) {}
