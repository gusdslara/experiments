package com.gustavolara.tasks.application.port.out;

import com.gustavolara.tasks.domain.model.TaskStats;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

public interface TaskStatsCachePort {
	CompletionStage<TaskStats> getOrCompute(Supplier<CompletionStage<TaskStats>> loader);

	CompletionStage<Void> invalidate();
}
