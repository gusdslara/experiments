package com.gustavolara.tasks.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(
		packages = "com.gustavolara.tasks",
		importOptions = ImportOption.DoNotIncludeTests.class)
public class HexagonalArchitectureTest {

	@ArchTest
	static final ArchRule domainMustStayPure = noClasses()
			.that()
			.resideInAPackage("..domain..")
			.should()
			.dependOnClassesThat()
			.resideInAnyPackage(
					"..application..",
					"..adapter..",
					"io.quarkus..",
					"jakarta..",
					"org.hibernate..",
					"org.jooq..",
					"org.eclipse..");

	@ArchTest
	static final ArchRule applicationPortsMustNotDependOnAdaptersOrFrameworks = noClasses()
			.that()
			.resideInAPackage("..application.port..")
			.should()
			.dependOnClassesThat()
			.resideInAnyPackage(
					"..application.service..",
					"..adapter..",
					"io.quarkus..",
					"jakarta..",
					"org.hibernate..",
					"org.jooq..",
					"org.eclipse..");

	@ArchTest
	static final ArchRule applicationServicesMustNotDependOnAdaptersOrPersistenceDetails = noClasses()
			.that()
			.resideInAPackage("..application.service..")
			.should()
			.dependOnClassesThat()
			.resideInAnyPackage(
					"..adapter..",
					"io.quarkus..",
					"jakarta.persistence..",
					"jakarta.ws.rs..",
					"org.hibernate..",
					"org.jooq..");

	@ArchTest
	static final ArchRule inboundAdaptersMustNotDependOnOutboundAdapters = noClasses()
			.that()
			.resideInAPackage("..adapter.in..")
			.should()
			.dependOnClassesThat()
			.resideInAnyPackage("..adapter.out..");

	@ArchTest
	static final ArchRule outboundAdaptersMustNotDependOnInboundAdapters = noClasses()
			.that()
			.resideInAPackage("..adapter.out..")
			.should()
			.dependOnClassesThat()
			.resideInAnyPackage("..adapter.in..");
}
