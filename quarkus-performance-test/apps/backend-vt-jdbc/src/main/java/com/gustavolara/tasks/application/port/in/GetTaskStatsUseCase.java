package com.gustavolara.tasks.application.port.in;

import com.gustavolara.tasks.domain.model.TaskStats;

public interface GetTaskStatsUseCase {
	TaskStats getStats();

	TaskStats getStatsUncached();
}
