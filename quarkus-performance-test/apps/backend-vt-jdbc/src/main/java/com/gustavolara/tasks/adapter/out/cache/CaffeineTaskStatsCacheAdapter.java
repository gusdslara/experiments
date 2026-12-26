package com.gustavolara.tasks.adapter.out.cache;

import com.gustavolara.tasks.application.port.out.TaskStatsCachePort;
import com.gustavolara.tasks.domain.model.TaskStats;
import io.quarkus.cache.Cache;
import io.quarkus.cache.CacheName;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.function.Supplier;

@ApplicationScoped
public class CaffeineTaskStatsCacheAdapter implements TaskStatsCachePort {

	private static final String STATS_KEY = "global";

	private final Cache cache;

	public CaffeineTaskStatsCacheAdapter(@CacheName("tasks-stats") Cache cache) {
		this.cache = cache;
	}

	@Override
	public TaskStats getOrCompute(Supplier<TaskStats> loader) {
		return cache.get(STATS_KEY, k -> loader.get()).await().indefinitely();
	}

	@Override
	public void invalidate() {
		cache.invalidate(STATS_KEY).await().indefinitely();
	}
}
