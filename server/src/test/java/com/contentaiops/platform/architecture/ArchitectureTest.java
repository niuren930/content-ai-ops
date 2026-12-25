package com.contentaiops.platform.architecture;

import org.junit.jupiter.api.Tag;
import org.springframework.web.bind.annotation.RestController;

import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** 后端分层依赖约束，防止接口层和领域层反向依赖基础设施。 */
@AnalyzeClasses(packages = "com.contentaiops.platform")
@Tag("architecture")
public class ArchitectureTest {
    @ArchTest
    static final ArchRule restAdaptersDoNotDependOnInfrastructure = noClasses()
            .that().resideInAnyPackage("com.contentaiops.platform.interfaces.rest..")
            .should().dependOnClassesThat().resideInAnyPackage("com.contentaiops.platform.infrastructure..");

    @ArchTest
    static final ArchRule applicationDoesNotDependOnInfrastructure = noClasses()
            .that().resideInAnyPackage("com.contentaiops.platform.application..")
            .should().dependOnClassesThat().resideInAnyPackage("com.contentaiops.platform.infrastructure..");

    @ArchTest
    static final ArchRule applicationDoesNotDependOnRest = noClasses()
            .that().resideInAnyPackage("com.contentaiops.platform.application..")
            .should().dependOnClassesThat().resideInAnyPackage("com.contentaiops.platform.interfaces..");

    @ArchTest
    static final ArchRule infrastructureDoesNotDependOnRest = noClasses()
            .that().resideInAnyPackage("com.contentaiops.platform.infrastructure..")
            .should().dependOnClassesThat().resideInAnyPackage("com.contentaiops.platform.interfaces..");

    @ArchTest
    static final ArchRule persistenceUsesMybatisPlusInsteadOfJdbcTemplate = noClasses()
            .should().dependOnClassesThat().haveFullyQualifiedName("org.springframework.jdbc.core.JdbcTemplate");

    @ArchTest
    static final ArchRule domainDoesNotDependOnFrameworks = noClasses()
            .that().resideInAnyPackage("com.contentaiops.platform.domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework..", "com.baomidou..", "org.apache.ibatis..", "jakarta..", "cn.dev33..");

    @ArchTest
    static final ArchRule portsDoNotDependOnAdapters = noClasses()
            .that().resideInAnyPackage("com.contentaiops.platform.application.port..").should()
            .dependOnClassesThat().resideInAnyPackage("com.contentaiops.platform.infrastructure..",
                    "com.contentaiops.platform.interfaces..");

    @ArchTest
    static final ArchRule restControllersHaveControllerSuffix = classes()
            .that().resideInAnyPackage("com.contentaiops.platform.interfaces.rest..")
            .and().areAnnotatedWith(RestController.class)
            .should().haveSimpleNameEndingWith("Controller");
}
