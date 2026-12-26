package com.gustavolara.tasks.application.port.out;

import com.gustavolara.tasks.domain.model.TaskStats;
import java.util.function.Supplier;

public interface TaskStatsCachePort {
	TaskStats getOrCompute(Supplier<TaskStats> loader);

	void invalidate();
}
