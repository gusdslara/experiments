package com.gustavolara.tasks.domain.model;

public record TaskStats(
		long total,
		long completed,
		long active,
		long highPriorityActive,
		double completionRate
) {
	public static TaskStats of(long total, long completed, long highPriorityActive) {
		long active = Math.max(0L, total - completed);
		double rate = total == 0 ? 0.0 : Math.round((completed * 10000.0) / total) / 100.0;
		return new TaskStats(total, completed, active, highPriorityActive, rate);
	}
}
