package com.gustavolara.tasks.application.port.in;

import com.gustavolara.tasks.domain.model.TaskPriority;

public record CreateTaskCommand(String title, String description, TaskPriority priority) {}
