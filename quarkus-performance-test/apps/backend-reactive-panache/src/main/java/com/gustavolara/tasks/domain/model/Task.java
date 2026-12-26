package com.gustavolara.tasks.domain.model;

import com.gustavolara.tasks.domain.exception.DomainException;
import java.time.Instant;
import java.util.Objects;

public record Task(
		Long id,
		String title,
		String description,
		boolean done,
		TaskPriority priority,
		Instant createdAt,
		Instant updatedAt,
		long version
) {
	public static final int MAX_TITLE_LENGTH = 160;
	public static final int MAX_DESCRIPTION_LENGTH = 1000;

	public Task {
		if (title == null || title.isBlank()) {
			throw new DomainException("Task title must not be blank");
		}
		title = title.trim();
		if (title.length() > MAX_TITLE_LENGTH) {
			throw new DomainException("Task title must not exceed " + MAX_TITLE_LENGTH + " characters");
		}
		if (description != null) {
			description = description.trim();
			if (description.isEmpty()) {
				description = null;
			} else if (description.length() > MAX_DESCRIPTION_LENGTH) {
				throw new DomainException(
						"Task description must not exceed " + MAX_DESCRIPTION_LENGTH + " characters");
			}
		}
		priority = Objects.requireNonNullElse(priority, TaskPriority.MEDIUM);
		createdAt = Objects.requireNonNullElseGet(createdAt, Instant::now);
		updatedAt = Objects.requireNonNullElse(updatedAt, createdAt);
	}

	public static Task create(String title, String description, TaskPriority priority) {
		Instant now = Instant.now();
		return new Task(null, title, description, false, priority, now, now, 0L);
	}

	public Task update(String newTitle, String newDescription, Boolean newDone, TaskPriority newPriority) {
		return new Task(
				this.id,
				newTitle != null ? newTitle : this.title,
				newDescription != null ? newDescription : this.description,
				newDone != null ? newDone : this.done,
				newPriority != null ? newPriority : this.priority,
				this.createdAt,
				Instant.now(),
				this.version
		);
	}
}
