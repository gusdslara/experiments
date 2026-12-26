package com.gustavolara.tasks.adapter.out.cache;

import com.gustavolara.tasks.application.port.out.TaskStatsCachePort;
import com.gustavolara.tasks.domain.model.TaskStats;
import io.quarkus.cache.Cache;
import io.quarkus.cache.CacheName;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

@ApplicationScoped
public class ReactiveCaffeineStatsCacheAdapter implements TaskStatsCachePort {

	private static final String STATS_KEY = "global";

	private final Cache cache;

	public ReactiveCaffeineStatsCacheAdapter(@CacheName("tasks-stats") Cache cache) {
		this.cache = cache;
	}

	@Override
	public CompletionStage<TaskStats> getOrCompute(Supplier<CompletionStage<TaskStats>> loader) {
		return cache
				.getAsync(STATS_KEY, k -> Uni.createFrom().completionStage(loader.get()))
				.subscribeAsCompletionStage();
	}

	@Override
	public CompletionStage<Void> invalidate() {
		return cache.invalidate(STATS_KEY).subscribeAsCompletionStage();
	}
}
