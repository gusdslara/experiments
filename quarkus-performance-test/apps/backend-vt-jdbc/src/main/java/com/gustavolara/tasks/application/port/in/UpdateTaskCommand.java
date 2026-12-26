package com.gustavolara.tasks.application.port.in;

import com.gustavolara.tasks.domain.model.TaskPriority;

public record UpdateTaskCommand(
		Long id,
		String title,
		String description,
		Boolean done,
		TaskPriority priority
) {}
