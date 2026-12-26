package com.gustavolara.tasks.adapter.in.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

@QuarkusTest
class TaskResourceTest {

	@Test
	void listsSeededTasksAndFiltersViaJooq() {
		given()
				.queryParam("status", "ALL")
				.queryParam("sortBy", "PRIORITY")
				.queryParam("sortDir", "DESC")
				.when()
				.get("/api/v1/tasks")
				.then()
				.statusCode(200)
				.body("total", greaterThanOrEqualTo(3))
				.body("items[0].priority", equalTo("HIGH"));

		given()
				.queryParam("search", "quarkus")
				.queryParam("status", "ACTIVE")
				.when()
				.get("/api/v1/tasks")
				.then()
				.statusCode(200)
				.body("items", hasSize(1))
				.body("items[0].title", equalTo("Connect SvelteKit to Quarkus API"));
	}

	@Test
	void returnsAggregatedStatsViaJooq() {
		String etag = given()
				.when()
				.get("/api/v1/tasks/stats")
				.then()
				.statusCode(200)
				.header("ETag", notNullValue())
				.body("total", greaterThanOrEqualTo(3))
				.body("completed", greaterThanOrEqualTo(2))
				.body("highPriorityActive", greaterThanOrEqualTo(1))
				.extract()
				.header("ETag");

		given()
				.header("If-None-Match", etag)
				.when()
				.get("/api/v1/tasks/stats")
				.then()
				.statusCode(304);

		given()
				.when()
				.get("/api/v1/tasks/stats/raw")
				.then()
				.statusCode(200)
				.body("total", greaterThanOrEqualTo(3));
	}

	@Test
	void paginatesWithKeysetCursor() {
		var first = given()
				.queryParam("size", 2)
				.when()
				.get("/api/v1/tasks/keyset")
				.then()
				.statusCode(200)
				.body("items", hasSize(2))
				.body("hasMore", equalTo(true))
				.body("nextCursorId", notNullValue())
				.body("nextCursorCreatedAt", notNullValue())
				.extract();

		String cursorTs = first.path("nextCursorCreatedAt");
		Number cursorId = first.path("nextCursorId");

		given()
				.queryParam("size", 2)
				.queryParam("cursorCreatedAt", cursorTs)
				.queryParam("cursorId", cursorId.longValue())
				.when()
				.get("/api/v1/tasks/keyset")
				.then()
				.statusCode(200)
				.body("items", hasSize(greaterThanOrEqualTo(1)));
	}

	@Test
	void fullCrudLifecycleOnVirtualThreads() {
		Integer id = given()
				.contentType(ContentType.JSON)
				.body(
						"""
						{
						  "title": "Benchmark Virtual Threads",
						  "description": "Compare p99 latency vs Go",
						  "priority": "HIGH"
						}
						""")
				.when()
				.post("/api/v1/tasks")
				.then()
				.statusCode(201)
				.body("id", notNullValue())
				.body("title", equalTo("Benchmark Virtual Threads"))
				.body("priority", equalTo("HIGH"))
				.body("done", equalTo(false))
				.extract()
				.path("id");

		given()
				.when()
				.get("/api/v1/tasks/{id}", id)
				.then()
				.statusCode(200)
				.body("id", equalTo(id));

		given()
				.contentType(ContentType.JSON)
				.body("""
						{
						  "done": true,
						  "priority": "LOW"
						}
						""")
				.when()
				.patch("/api/v1/tasks/{id}", id)
				.then()
				.statusCode(200)
				.body("done", equalTo(true))
				.body("priority", equalTo("LOW"))
				.body("version", equalTo(1));

		given()
				.when()
				.delete("/api/v1/tasks/{id}", id)
				.then()
				.statusCode(204);

		given()
				.when()
				.get("/api/v1/tasks/{id}", id)
				.then()
				.statusCode(404)
				.body("title", equalTo("Task Not Found"));
	}

	@Test
	void validatesCreatePayload() {
		given()
				.contentType(ContentType.JSON)
				.body("""
						{
						  "title": "   "
						}
						""")
				.when()
				.post("/api/v1/tasks")
				.then()
				.statusCode(400)
				.body("title", equalTo("Validation Failed"));
	}

	@Test
	void exposesObservabilityEndpoints() {
		given().when().get("/q/health/live").then().statusCode(200).body("status", equalTo("UP"));
		given().when().get("/q/health/ready").then().statusCode(200).body("status", equalTo("UP"));
		given().when().get("/q/openapi").then().statusCode(200);
		given().when().get("/q/metrics").then().statusCode(200);
	}
}
