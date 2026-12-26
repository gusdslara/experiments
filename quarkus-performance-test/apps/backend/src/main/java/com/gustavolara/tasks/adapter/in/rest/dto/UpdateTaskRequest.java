package com.gustavolara.tasks.adapter.in.rest.dto;

import com.gustavolara.tasks.domain.model.TaskPriority;
import jakarta.validation.constraints.Size;

public record UpdateTaskRequest(
		@Size(max = 160, message = "title must not exceed 160 characters")
		String title,

		@Size(max = 1000, message = "description must not exceed 1000 characters")
		String description,

		Boolean done,

		TaskPriority priority
) {}
