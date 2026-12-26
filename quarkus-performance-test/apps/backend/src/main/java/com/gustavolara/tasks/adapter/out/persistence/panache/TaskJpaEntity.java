package com.gustavolara.tasks.adapter.out.persistence.panache;

import com.gustavolara.tasks.domain.model.TaskPriority;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

@Entity
@Table(name = "tasks")
public class TaskJpaEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	public Long id;

	@Column(nullable = false, length = 160)
	public String title;

	@Column(length = 1000)
	public String description;

	@Column(nullable = false)
	public boolean done;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 16)
	public TaskPriority priority;

	@Column(name = "created_at", nullable = false)
	public Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	public Instant updatedAt;

	@Version
	@Column(nullable = false)
	public long version;
}
