package com.gustavolara.tasks.adapter.out.persistence.rpanache;

import io.quarkus.hibernate.reactive.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class TaskReactiveRepository implements PanacheRepository<TaskEntity> {}