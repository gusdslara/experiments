package com.gustavolara.tasks.application.service;

import com.gustavolara.tasks.application.port.in.CreateTaskCommand;
import com.gustavolara.tasks.application.port.in.CreateTaskUseCase;
import com.gustavolara.tasks.application.port.in.DeleteTaskUseCase;
import com.gustavolara.tasks.application.port.in.GetTaskStatsUseCase;
import com.gustavolara.tasks.application.port.in.GetTaskUseCase;
import com.gustavolara.tasks.application.port.in.ListTasksUseCase;
import com.gustavolara.tasks.application.port.in.UpdateTaskCommand;
import com.gustavolara.tasks.application.port.in.UpdateTaskUseCase;
import com.gustavolara.tasks.application.port.out.TaskQueryPort;
import com.gustavolara.tasks.application.port.out.TaskRepositoryPort;
import com.gustavolara.tasks.application.port.out.TaskStatsCachePort;
import com.gustavolara.tasks.domain.exception.TaskNotFoundException;
import com.gustavolara.tasks.domain.model.KeysetResult;
import com.gustavolara.tasks.domain.model.PageResult;
import com.gustavolara.tasks.domain.model.Task;
import com.gustavolara.tasks.domain.model.TaskFilter;
import com.gustavolara.tasks.domain.model.TaskPriority;
import com.gustavolara.tasks.domain.model.TaskStats;
import com.gustavolara.tasks.domain.model.TaskStatus;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.concurrent.CompletionStage;

@ApplicationScoped
public class TaskApplicationService
		implements CreateTaskUseCase,
				GetTaskUseCase,
				ListTasksUseCase,
				UpdateTaskUseCase,
				DeleteTaskUseCase,
				GetTaskStatsUseCase {

	private final TaskRepositoryPort taskRepository;
	private final TaskQueryPort taskQuery;
	private final TaskStatsCachePort statsCache;

	public TaskApplicationService(
			TaskRepositoryPort taskRepository,
			TaskQueryPort taskQuery,
			TaskStatsCachePort statsCache) {
		this.taskRepository = taskRepository;
		this.taskQuery = taskQuery;
		this.statsCache = statsCache;
	}

	@Override
	public CompletionStage<Task> create(CreateTaskCommand command) {
		Task task = Task.create(command.title(), command.description(), command.priority());
		return taskRepository
				.insert(task)
				.thenCompose(saved -> statsCache.invalidate().thenApply(ignored -> saved));
	}

	@Override
	public CompletionStage<Task> getById(Long id) {
		return taskRepository
				.findById(id)
				.thenApply(opt -> opt.orElseThrow(() -> new TaskNotFoundException(id)));
	}

	@Override
	public CompletionStage<PageResult<Task>> list(TaskFilter filter) {
		return taskQuery.search(filter);
	}

	@Override
	public CompletionStage<KeysetResult<Task>> listKeyset(
			TaskStatus status,
			TaskPriority priority,
			String search,
			Instant cursorCreatedAt,
			Long cursorId,
			int size) {
		int boundedSize = Math.min(100, Math.max(1, size));
		return taskQuery.searchKeyset(status, priority, search, cursorCreatedAt, cursorId, boundedSize);
	}

	@Override
	public CompletionStage<Task> update(UpdateTaskCommand command) {
		return taskRepository
				.findById(command.id())
				.thenApply(opt -> opt.orElseThrow(() -> new TaskNotFoundException(command.id())))
				.thenApply(existing -> existing.update(
						command.title(), command.description(), command.done(), command.priority()))
				.thenCompose(taskRepository::update)
				.thenCompose(saved -> statsCache.invalidate().thenApply(ignored -> saved));
	}

	@Override
	public CompletionStage<Void> delete(Long id) {
		return taskRepository
				.deleteById(id)
				.thenCompose(deleted -> {
					if (!deleted) {
						throw new TaskNotFoundException(id);
					}
					return statsCache.invalidate();
				});
	}

	@Override
	public CompletionStage<TaskStats> getStats() {
		return statsCache.getOrCompute(taskQuery::aggregateStats);
	}

	@Override
	public CompletionStage<TaskStats> getStatsUncached() {
		return taskQuery.aggregateStats();
	}
}
