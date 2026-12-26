package com.gustavolara.tasks.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.gustavolara.tasks.domain.exception.DomainException;
import com.gustavolara.tasks.domain.model.Task;
import com.gustavolara.tasks.domain.model.TaskPriority;
import com.gustavolara.tasks.domain.model.TaskStats;
import org.junit.jupiter.api.Test;

class TaskTest {

	@Test
	void createsTrimmedTaskWithDefaults() {
		Task task = Task.create("  Write docs  ", "   ", null);

		assertEquals("Write docs", task.title());
		assertNull(task.description());
		assertFalse(task.done());
		assertEquals(TaskPriority.MEDIUM, task.priority());
	}

	@Test
	void rejectsBlankTitle() {
		assertThrows(DomainException.class, () -> Task.create("   ", null, TaskPriority.LOW));
	}

	@Test
	void updatesFieldsSelectively() {
		Task original = Task.create("Initial", "Notes", TaskPriority.LOW);
		Task updated = original.update(null, null, true, TaskPriority.HIGH);

		assertEquals("Initial", updated.title());
		assertEquals("Notes", updated.description());
		assertTrue(updated.done());
		assertEquals(TaskPriority.HIGH, updated.priority());
	}

	@Test
	void computesStatsAndCompletionRate() {
		TaskStats stats = TaskStats.of(4, 3, 1);

		assertEquals(4, stats.total());
		assertEquals(3, stats.completed());
		assertEquals(1, stats.active());
		assertEquals(1, stats.highPriorityActive());
		assertEquals(75.0, stats.completionRate());
	}
}
