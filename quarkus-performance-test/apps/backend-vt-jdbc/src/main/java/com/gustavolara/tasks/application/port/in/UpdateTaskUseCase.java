package com.gustavolara.tasks.application.port.in;

import com.gustavolara.tasks.domain.model.Task;

public interface UpdateTaskUseCase {
	Task update(UpdateTaskCommand command);
}
