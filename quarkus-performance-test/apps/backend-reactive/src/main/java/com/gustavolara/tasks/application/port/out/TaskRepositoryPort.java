package com.gustavolara.tasks.application.port.out;

import com.gustavolara.tasks.domain.model.Task;
import java.util.Optional;
import java.util.concurrent.CompletionStage;

public interface TaskRepositoryPort {
	CompletionStage<Task> insert(Task task);

	CompletionStage<Task> update(Task task);

	CompletionStage<Optional<Task>> findById(Long id);

	CompletionStage<Boolean> deleteById(Long id);
}
