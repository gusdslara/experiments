package com.gustavolara.tasks.domain.exception;

public class TaskNotFoundException extends DomainException {
	private final Long taskId;

	public TaskNotFoundException(Long taskId) {
		super("Task not found with id: " + taskId);
		this.taskId = taskId;
	}

	public Long getTaskId() {
		return taskId;
	}
}
