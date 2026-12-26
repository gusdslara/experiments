package com.gustavolara.tasks.application.port.in;

import com.gustavolara.tasks.domain.model.Task;

public interface CreateTaskUseCase {
	Task create(CreateTaskCommand command);
}
