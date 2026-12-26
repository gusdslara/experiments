package com.gustavolara.tasks.adapter.in.rest.dto;

import com.gustavolara.tasks.domain.model.TaskPriority;
import java.time.Instant;

public record TaskResponse(
		Long id,
		String title,
		String description,
		boolean done,
		TaskPriority priority,
		Instant createdAt,
		Instant updatedAt,
		long version
) {}
