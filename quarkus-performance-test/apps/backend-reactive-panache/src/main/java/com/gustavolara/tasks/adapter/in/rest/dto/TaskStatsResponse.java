package com.gustavolara.tasks.adapter.in.rest.dto;

public record TaskStatsResponse(
		long total,
		long completed,
		long active,
		long highPriorityActive,
		double completionRate
) {}
