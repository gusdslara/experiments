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
import jakarta.transaction.Transactional;
import java.time.Instant;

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
	@Transactional
	public Task create(CreateTaskCommand command) {
		Task task = Task.create(command.title(), command.description(), command.priority());
		Task saved = taskRepository.save(task);
		statsCache.invalidate();
		return saved;
	}

	@Override
	public Task getById(Long id) {
		return taskRepository.findById(id).orElseThrow(() -> new TaskNotFoundException(id));
	}

	@Override
	public PageResult<Task> list(TaskFilter filter) {
		return taskQuery.search(filter);
	}

	@Override
	public KeysetResult<Task> listKeyset(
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
	@Transactional
	public Task update(UpdateTaskCommand command) {
		Task existing = taskRepository
				.findById(command.id())
				.orElseThrow(() -> new TaskNotFoundException(command.id()));
		Task updated = existing.update(
				command.title(), command.description(), command.done(), command.priority());
		Task saved = taskRepository.save(updated);
		statsCache.invalidate();
		return saved;
	}

	@Override
	@Transactional
	public void delete(Long id) {
		boolean deleted = taskRepository.deleteById(id);
		if (!deleted) {
			throw new TaskNotFoundException(id);
		}
		statsCache.invalidate();
	}

	@Override
	public TaskStats getStats() {
		return statsCache.getOrCompute(taskQuery::aggregateStats);
	}

	@Override
	public TaskStats getStatsUncached() {
		return taskQuery.aggregateStats();
	}
}
