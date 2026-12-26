package com.gustavolara.tasks.application.port.out;

import com.gustavolara.tasks.domain.model.Task;
import java.util.Optional;

public interface TaskRepositoryPort {
	Task save(Task task);

	Optional<Task> findById(Long id);

	boolean deleteById(Long id);
}
