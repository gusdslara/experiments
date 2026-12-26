package com.gustavolara.tasks.application.port.out;

import com.gustavolara.tasks.domain.model.KeysetResult;
import com.gustavolara.tasks.domain.model.PageResult;
import com.gustavolara.tasks.domain.model.Task;
import com.gustavolara.tasks.domain.model.TaskFilter;
import com.gustavolara.tasks.domain.model.TaskPriority;
import com.gustavolara.tasks.domain.model.TaskStats;
import com.gustavolara.tasks.domain.model.TaskStatus;
import java.time.Instant;

public interface TaskQueryPort {
	PageResult<Task> search(TaskFilter filter);

	KeysetResult<Task> searchKeyset(
			TaskStatus status,
			TaskPriority priority,
			String search,
			Instant cursorCreatedAt,
			Long cursorId,
			int size);

	TaskStats aggregateStats();
}
