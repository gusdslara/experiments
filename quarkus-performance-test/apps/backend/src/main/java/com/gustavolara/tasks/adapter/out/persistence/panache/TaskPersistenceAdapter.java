package com.gustavolara.tasks.adapter.out.persistence.panache;

import com.gustavolara.tasks.application.port.out.TaskRepositoryPort;
import com.gustavolara.tasks.domain.model.Task;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Optional;

@ApplicationScoped
public class TaskPersistenceAdapter implements TaskRepositoryPort {

	private final TaskPanacheRepository repository;

	public TaskPersistenceAdapter(TaskPanacheRepository repository) {
		this.repository = repository;
	}

	@Override
	public Task save(Task task) {
		TaskJpaEntity entity;
		if (task.id() == null) {
			entity = new TaskJpaEntity();
			applyDomain(task, entity);
			repository.persist(entity);
			return toDomain(entity);
		}
		entity = repository.findById(task.id());
		if (entity == null) {
			throw new IllegalStateException("Task entity missing for id: " + task.id());
		}
		applyDomain(task, entity);
		repository.flush();
		return toDomain(entity);
	}

	@Override
	public Optional<Task> findById(Long id) {
		return repository.findByIdOptional(id).map(TaskPersistenceAdapter::toDomain);
	}

	@Override
	public boolean deleteById(Long id) {
		return repository.deleteById(id);
	}

	private static void applyDomain(Task task, TaskJpaEntity entity) {
		entity.title = task.title();
		entity.description = task.description();
		entity.done = task.done();
		entity.priority = task.priority();
		entity.createdAt = task.createdAt();
		entity.updatedAt = task.updatedAt();
	}

	private static Task toDomain(TaskJpaEntity entity) {
		return new Task(
				entity.id,
				entity.title,
				entity.description,
				entity.done,
				entity.priority,
				entity.createdAt,
				entity.updatedAt,
				entity.version
		);
	}
}
