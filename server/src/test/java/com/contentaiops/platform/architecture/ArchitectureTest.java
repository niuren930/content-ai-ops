package com.contentaiops.platform.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 后端分层依赖约束。
 *
 * <p>刻意不使用 ArchUnit 的 JUnit 引擎（{@code @ArchTest}）：该引擎在 JUnit Platform 1.11 下会静默跳过规则，
 * 导致守护失效。改为显式调用 {@link ArchRule#check(JavaClasses)}，保证每条规则真实执行并独立报告失败。
 */
class ArchitectureTest {

    private static final String ROOT = "com.contentaiops.platform";
    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
    }

    @Test
    void restAdaptersDoNotDependOnInfrastructure() {
        noClasses()
                .that()
                .resideInAnyPackage(ROOT + ".interfaces.rest..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(ROOT + ".infrastructure..")
                .because("接口层只能通过应用层访问领域，不得绕过端口直接触碰基础设施")
                .check(classes);
    }

    @Test
    void applicationDoesNotDependOnInfrastructure() {
        noClasses()
                .that()
                .resideInAnyPackage(ROOT + ".application..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(ROOT + ".infrastructure..")
                .because("应用层只能依赖出站端口，由基础设施层实现端口后注入")
                .check(classes);
    }

    @Test
    void applicationDoesNotDependOnRest() {
        noClasses()
                .that()
                .resideInAnyPackage(ROOT + ".application..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(ROOT + ".interfaces..")
                .check(classes);
    }

    @Test
    void infrastructureDoesNotDependOnRest() {
        noClasses()
                .that()
                .resideInAnyPackage(ROOT + ".infrastructure..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(ROOT + ".interfaces..")
                .check(classes);
    }

    @Test
    void applicationDoesNotDependOnSaToken() {
        noClasses()
                .that()
                .resideInAnyPackage(ROOT + ".application..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("cn.dev33..")
                .because("鉴权框架必须经由 SessionPort 隔离，便于替换与单测")
                .check(classes);
    }

    @Test
    void persistenceUsesMybatisPlusInsteadOfJdbcTemplate() {
        noClasses()
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName("org.springframework.jdbc.core.JdbcTemplate")
                .check(classes);
    }

    @Test
    void domainDoesNotDependOnFrameworks() {
        noClasses()
                .that()
                .resideInAnyPackage(ROOT + ".domain..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "org.springframework..", "com.baomidou..", "org.apache.ibatis..", "jakarta..", "cn.dev33..")
                .because("领域层必须保持纯净，不依赖任何框架")
                .check(classes);
    }

    @Test
    void portsDoNotDependOnAdapters() {
        noClasses()
                .that()
                .resideInAnyPackage(ROOT + ".application.port..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(ROOT + ".infrastructure..", ROOT + ".interfaces..")
                .check(classes);
    }

    @Test
    void restControllersHaveControllerSuffix() {
        classes()
                .that()
                .resideInAnyPackage(ROOT + ".interfaces.rest..")
                .and()
                .areAnnotatedWith(org.springframework.web.bind.annotation.RestController.class)
                .should()
                .haveSimpleNameEndingWith("Controller")
                .check(classes);
    }
}
