package com.gustavolara.tasks.adapter.in.rest.dto;

import java.time.Instant;

public record ProblemResponse(
		String title,
		int status,
		String detail,
		Instant timestamp
) {
	public static ProblemResponse of(String title, int status, String detail) {
		return new ProblemResponse(title, status, detail, Instant.now());
	}
}
