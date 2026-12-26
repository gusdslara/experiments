package com.gustavolara.tasks.adapter.in.rest.dto;

import java.util.List;

public record PageResponse<T>(
		List<T> items,
		long total,
		int page,
		int size,
		int totalPages
) {}
