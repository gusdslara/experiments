package com.gustavolara.tasks.adapter.in.rest.mapper;

import com.gustavolara.tasks.adapter.in.rest.dto.CreateTaskRequest;
import com.gustavolara.tasks.adapter.in.rest.dto.KeysetResponse;
import com.gustavolara.tasks.adapter.in.rest.dto.PageResponse;
import com.gustavolara.tasks.adapter.in.rest.dto.TaskResponse;
import com.gustavolara.tasks.adapter.in.rest.dto.TaskStatsResponse;
import com.gustavolara.tasks.adapter.in.rest.dto.UpdateTaskRequest;
import com.gustavolara.tasks.application.port.in.CreateTaskCommand;
import com.gustavolara.tasks.application.port.in.UpdateTaskCommand;
import com.gustavolara.tasks.domain.model.KeysetResult;
import com.gustavolara.tasks.domain.model.PageResult;
import com.gustavolara.tasks.domain.model.Task;
import com.gustavolara.tasks.domain.model.TaskStats;

public final class TaskRestMapper {

	private TaskRestMapper() {}

	public static CreateTaskCommand toCreateCommand(CreateTaskRequest request) {
		return new CreateTaskCommand(request.title(), request.description(), request.priority());
	}

	public static UpdateTaskCommand toUpdateCommand(Long id, UpdateTaskRequest request) {
		return new UpdateTaskCommand(
				id, request.title(), request.description(), request.done(), request.priority());
	}

	public static TaskResponse toResponse(Task task) {
		return new TaskResponse(
				task.id(),
				task.title(),
				task.description(),
				task.done(),
				task.priority(),
				task.createdAt(),
				task.updatedAt(),
				task.version()
		);
	}

	public static PageResponse<TaskResponse> toPageResponse(PageResult<Task> page) {
		return new PageResponse<>(
				page.items().stream().map(TaskRestMapper::toResponse).toList(),
				page.total(),
				page.page(),
				page.size(),
				page.totalPages()
		);
	}

	public static KeysetResponse<TaskResponse> toKeysetResponse(KeysetResult<Task> keyset) {
		return new KeysetResponse<>(
				keyset.items().stream().map(TaskRestMapper::toResponse).toList(),
				keyset.nextCursorCreatedAt(),
				keyset.nextCursorId(),
				keyset.hasMore());
	}

	public static TaskStatsResponse toStatsResponse(TaskStats stats) {
		return new TaskStatsResponse(
				stats.total(),
				stats.completed(),
				stats.active(),
				stats.highPriorityActive(),
				stats.completionRate()
		);
	}
}
