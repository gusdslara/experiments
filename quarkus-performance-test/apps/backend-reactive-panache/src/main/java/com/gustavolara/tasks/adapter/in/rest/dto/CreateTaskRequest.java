package com.gustavolara.tasks.adapter.in.rest.dto;

import com.gustavolara.tasks.domain.model.TaskPriority;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateTaskRequest(
		@NotBlank(message = "title is required")
		@Size(max = 160, message = "title must not exceed 160 characters")
		String title,

		@Size(max = 1000, message = "description must not exceed 1000 characters")
		String description,

		TaskPriority priority
) {}
