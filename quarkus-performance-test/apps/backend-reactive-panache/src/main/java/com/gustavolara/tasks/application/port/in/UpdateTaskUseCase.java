package com.gustavolara.tasks.application.port.in;

import com.gustavolara.tasks.domain.model.Task;
import java.util.concurrent.CompletionStage;

public interface UpdateTaskUseCase {
	CompletionStage<Task> update(UpdateTaskCommand command);
}
