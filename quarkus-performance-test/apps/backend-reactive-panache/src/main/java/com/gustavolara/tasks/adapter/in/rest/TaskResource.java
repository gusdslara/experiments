package com.gustavolara.tasks.adapter.in.rest;

import com.gustavolara.tasks.adapter.in.rest.dto.CreateTaskRequest;
import com.gustavolara.tasks.adapter.in.rest.dto.KeysetResponse;
import com.gustavolara.tasks.adapter.in.rest.dto.PageResponse;
import com.gustavolara.tasks.adapter.in.rest.dto.TaskResponse;
import com.gustavolara.tasks.adapter.in.rest.dto.TaskStatsResponse;
import com.gustavolara.tasks.adapter.in.rest.dto.UpdateTaskRequest;
import com.gustavolara.tasks.adapter.in.rest.mapper.TaskRestMapper;
import com.gustavolara.tasks.application.port.in.CreateTaskUseCase;
import com.gustavolara.tasks.application.port.in.DeleteTaskUseCase;
import com.gustavolara.tasks.application.port.in.GetTaskStatsUseCase;
import com.gustavolara.tasks.application.port.in.GetTaskUseCase;
import com.gustavolara.tasks.application.port.in.ListTasksUseCase;
import com.gustavolara.tasks.application.port.in.UpdateTaskUseCase;
import com.gustavolara.tasks.domain.model.TaskFilter;
import com.gustavolara.tasks.domain.model.TaskFilter.SortDirection;
import com.gustavolara.tasks.domain.model.TaskFilter.SortField;
import com.gustavolara.tasks.domain.model.TaskPriority;
import com.gustavolara.tasks.domain.model.TaskStatus;
import io.smallrye.mutiny.Uni;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.EntityTag;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Request;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.eclipse.microprofile.faulttolerance.Bulkhead;
import org.eclipse.microprofile.faulttolerance.Timeout;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * Backend B: 100% non-blocking Quarkus REST (Vert.x event loop) + Mutiny Uni
 * + Vert.x Reactive PostgreSQL Client (zero ORM, zero JDBC).
 */
@Path("/api/v1/tasks")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Timeout(value = 5, unit = ChronoUnit.SECONDS)
@Bulkhead(64)
@Tag(name = "Tasks", description = "Task management API (Variant B: Mutiny + Reactive PgClient)")
public class TaskResource {

	private final CreateTaskUseCase createTask;
	private final GetTaskUseCase getTask;
	private final ListTasksUseCase listTasks;
	private final UpdateTaskUseCase updateTask;
	private final DeleteTaskUseCase deleteTask;
	private final GetTaskStatsUseCase getTaskStats;

	public TaskResource(
			CreateTaskUseCase createTask,
			GetTaskUseCase getTask,
			ListTasksUseCase listTasks,
			UpdateTaskUseCase updateTask,
			DeleteTaskUseCase deleteTask,
			GetTaskStatsUseCase getTaskStats) {
		this.createTask = createTask;
		this.getTask = getTask;
		this.listTasks = listTasks;
		this.updateTask = updateTask;
		this.deleteTask = deleteTask;
		this.getTaskStats = getTaskStats;
	}

	@GET
	@Operation(summary = "Search and paginate tasks (offset) via parallel reactive PgClient queries")
	public Uni<PageResponse<TaskResponse>> list(
			@QueryParam("status") @DefaultValue("ALL") TaskStatus status,
			@QueryParam("priority") TaskPriority priority,
			@QueryParam("search") String search,
			@QueryParam("sortBy") @DefaultValue("CREATED_AT") SortField sortBy,
			@QueryParam("sortDir") @DefaultValue("DESC") SortDirection sortDirection,
			@QueryParam("page") @DefaultValue("0") @Min(0) int page,
			@QueryParam("size") @DefaultValue("20") @Min(1) @Max(100) int size) {
		TaskFilter filter = new TaskFilter(status, priority, search, sortBy, sortDirection, page, size);
		return Uni.createFrom()
				.completionStage(() -> listTasks.list(filter))
				.map(TaskRestMapper::toPageResponse);
	}

	@GET
	@Path("/keyset")
	@Operation(summary = "Single-query keyset pagination (O(1) cursor seek, no COUNT(*))")
	public Uni<KeysetResponse<TaskResponse>> listKeyset(
			@QueryParam("status") @DefaultValue("ALL") TaskStatus status,
			@QueryParam("priority") TaskPriority priority,
			@QueryParam("search") String search,
			@QueryParam("cursorCreatedAt") String cursorCreatedAt,
			@QueryParam("cursorId") Long cursorId,
			@QueryParam("size") @DefaultValue("20") @Min(1) @Max(100) int size) {
		Instant cursorTs = (cursorCreatedAt == null || cursorCreatedAt.isBlank())
				? null
				: Instant.parse(cursorCreatedAt);
		return Uni.createFrom()
				.completionStage(() -> listTasks.listKeyset(status, priority, search, cursorTs, cursorId, size))
				.map(TaskRestMapper::toKeysetResponse);
	}

	@GET
	@Path("/stats")
	@Operation(summary = "Cached task statistics with ETag / 304 Not Modified")
	public Uni<Response> stats(@Context Request request) {
		return Uni.createFrom()
				.completionStage(getTaskStats::getStats)
				.map(stats -> {
					EntityTag etag = new EntityTag(
							stats.total() + ":" + stats.completed() + ":" + stats.highPriorityActive());
					Response.ResponseBuilder builder = request.evaluatePreconditions(etag);
					CacheControl cc = new CacheControl();
					cc.setMaxAge(5);
					if (builder != null) {
						return builder.cacheControl(cc).build();
					}
					return Response.ok(TaskRestMapper.toStatsResponse(stats))
							.tag(etag)
							.cacheControl(cc)
							.build();
				});
	}

	@GET
	@Path("/stats/raw")
	@Operation(summary = "Uncached task statistics directly from PostgreSQL (for benchmarking)")
	public Uni<TaskStatsResponse> statsRaw() {
		return Uni.createFrom()
				.completionStage(getTaskStats::getStatsUncached)
				.map(TaskRestMapper::toStatsResponse);
	}

	@GET
	@Path("/{id}")
	@Operation(summary = "Fetch a single task by ID")
	public Uni<TaskResponse> getById(@PathParam("id") Long id) {
		return Uni.createFrom()
				.completionStage(() -> getTask.getById(id))
				.map(TaskRestMapper::toResponse);
	}

	@POST
	@Operation(summary = "Create a new task")
	public Uni<Response> create(@NotNull @Valid CreateTaskRequest request) {
		return Uni.createFrom()
				.completionStage(() -> createTask.create(TaskRestMapper.toCreateCommand(request)))
				.map(created -> Response.created(URI.create("/api/v1/tasks/" + created.id()))
						.entity(TaskRestMapper.toResponse(created))
						.build());
	}

	@PATCH
	@Path("/{id}")
	@Operation(summary = "Partially update a task (atomic SQL optimistic lock)")
	public Uni<TaskResponse> update(
			@PathParam("id") Long id, @NotNull @Valid UpdateTaskRequest request) {
		return Uni.createFrom()
				.completionStage(() -> updateTask.update(TaskRestMapper.toUpdateCommand(id, request)))
				.map(TaskRestMapper::toResponse);
	}

	@DELETE
	@Path("/{id}")
	@Operation(summary = "Delete a task by ID")
	public Uni<Response> delete(@PathParam("id") Long id) {
		return Uni.createFrom()
				.completionStage(() -> deleteTask.delete(id))
				.replaceWith(() -> Response.noContent().build());
	}
}
