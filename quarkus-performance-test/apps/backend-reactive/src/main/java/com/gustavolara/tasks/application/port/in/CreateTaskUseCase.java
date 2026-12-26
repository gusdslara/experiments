package com.gustavolara.tasks.application.port.in;

import com.gustavolara.tasks.domain.model.Task;
import java.util.concurrent.CompletionStage;

public interface CreateTaskUseCase {
	CompletionStage<Task> create(CreateTaskCommand command);
}
