package com.gustavolara.tasks.adapter.out.persistence.panache;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class TaskPanacheRepository implements PanacheRepositoryBase<TaskJpaEntity, Long> {}
