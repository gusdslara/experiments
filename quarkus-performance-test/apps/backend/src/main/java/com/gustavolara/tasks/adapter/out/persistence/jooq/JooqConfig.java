package com.gustavolara.tasks.adapter.out.persistence.jooq;

import io.agroal.api.AgroalDataSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.conf.RenderQuotedNames;
import org.jooq.conf.Settings;
import org.jooq.impl.DSL;

@ApplicationScoped
public class JooqConfig {

	@Produces
	@ApplicationScoped
	public DSLContext dslContext(AgroalDataSource dataSource) {
		Settings settings = new Settings()
				.withRenderQuotedNames(RenderQuotedNames.NEVER)
				.withExecuteLogging(false);
		return DSL.using(dataSource, SQLDialect.POSTGRES, settings);
	}
}
