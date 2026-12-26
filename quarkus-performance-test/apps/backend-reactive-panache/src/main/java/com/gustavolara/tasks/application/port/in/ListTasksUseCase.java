package com.gustavolara.tasks.application.port.in;

import com.gustavolara.tasks.domain.model.KeysetResult;
import com.gustavolara.tasks.domain.model.PageResult;
import com.gustavolara.tasks.domain.model.Task;
import com.gustavolara.tasks.domain.model.TaskFilter;
import com.gustavolara.tasks.domain.model.TaskPriority;
import com.gustavolara.tasks.domain.model.TaskStatus;
import java.time.Instant;
import java.util.concurrent.CompletionStage;

public interface ListTasksUseCase {
	CompletionStage<PageResult<Task>> list(TaskFilter filter);

	CompletionStage<KeysetResult<Task>> listKeyset(
			TaskStatus status,
			TaskPriority priority,
			String search,
			Instant cursorCreatedAt,
			Long cursorId,
			int size);
}
