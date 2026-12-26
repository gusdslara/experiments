package com.gustavolara.tasks.adapter.in.rest.exception;

import com.gustavolara.tasks.adapter.in.rest.dto.ProblemResponse;
import com.gustavolara.tasks.domain.exception.DomainException;
import com.gustavolara.tasks.domain.exception.TaskNotFoundException;
import jakarta.persistence.OptimisticLockException;
import jakarta.validation.ConstraintViolationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.stream.Collectors;
import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;
import org.eclipse.microprofile.faulttolerance.exceptions.TimeoutException;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

public class GlobalExceptionMapper {

	@ServerExceptionMapper
	public Response handleNotFound(TaskNotFoundException ex) {
		return json(Response.Status.NOT_FOUND, "Task Not Found", ex.getMessage());
	}

	@ServerExceptionMapper
	public Response handleDomain(DomainException ex) {
		return json(Response.Status.BAD_REQUEST, "Invalid Domain Operation", ex.getMessage());
	}

	@ServerExceptionMapper
	public Response handleValidation(ConstraintViolationException ex) {
		String detail = ex.getConstraintViolations().stream()
				.map(v -> v.getMessage())
				.sorted()
				.collect(Collectors.joining("; "));
		return json(Response.Status.BAD_REQUEST, "Validation Failed", detail);
	}

	@ServerExceptionMapper
	public Response handleOptimisticLock(OptimisticLockException ex) {
		return json(
				Response.Status.CONFLICT,
				"Conflict",
				"The task was modified concurrently; please retry");
	}

	@ServerExceptionMapper
	public Response handleTimeout(TimeoutException ex) {
		return json(
				Response.Status.GATEWAY_TIMEOUT,
				"Request Timeout",
				"Operation exceeded its time budget");
	}

	@ServerExceptionMapper
	public Response handleBulkhead(BulkheadException ex) {
		return json(
				Response.Status.SERVICE_UNAVAILABLE,
				"Server Busy",
				"Too many concurrent requests; please retry shortly");
	}

	private static Response json(Response.Status status, String title, String detail) {
		return Response.status(status)
				.type(MediaType.APPLICATION_JSON)
				.entity(ProblemResponse.of(title, status.getStatusCode(), detail))
				.build();
	}
}
