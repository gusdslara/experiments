package com.gustavolara.tasks.application.port.in;

import com.gustavolara.tasks.domain.model.TaskStats;
import java.util.concurrent.CompletionStage;

public interface GetTaskStatsUseCase {
	CompletionStage<TaskStats> getStats();

	CompletionStage<TaskStats> getStatsUncached();
}
