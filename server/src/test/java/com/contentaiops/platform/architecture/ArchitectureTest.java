package com.contentaiops.platform.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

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
    void applicationDoesNotDependOnCommonWebUtilitiesOrErrors() {
        noClasses()
                .that()
                .resideInAnyPackage(ROOT + ".application..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(ROOT + ".common..", ROOT + ".interfaces..")
                .because("应用用例必须显式接收请求、租户和审计上下文，不能依赖 Web 层的线程变量或错误模型")
                .check(classes);
    }

    @Test
    void commonDoesNotDependOnInnerLayers() {
        noClasses()
                .that()
                .resideInAnyPackage(ROOT + ".common..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        ROOT + ".application..", ROOT + ".domain..", ROOT + ".infrastructure..", ROOT + ".interfaces..")
                .because("公共上下文必须是所有层都可安全依赖的共享内核")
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
    void applicationDoesNotDependOnWebOrServletApis() {
        noClasses()
                .that()
                .resideInAnyPackage(ROOT + ".application..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("org.springframework.web..", "jakarta.servlet..")
                .because("文件上传流必须由 HTTP 适配器转换为应用命令，应用层不得依赖 Web 协议类型")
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

    /** 领域只能依赖自身和 JDK，禁止通过无框架的应用接口或适配器形成反向依赖。 */
    @Test
    void domainOnlyDependsOnDomainAndJdk() {
        classes()
                .that()
                .resideInAnyPackage(ROOT + ".domain..")
                .should()
                .onlyDependOnClassesThat()
                .resideInAnyPackage(ROOT + ".domain..", "java..")
                .because("领域规则不得依赖应用、共享上下文、适配器或第三方框架")
                .check(classes);
    }

    /** 数据库异常和驱动细节应由持久化适配器解释。 */
    @Test
    void applicationDoesNotDependOnPersistenceDetails() {
        noClasses()
                .that()
                .resideInAnyPackage(ROOT + ".application..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "org.springframework.dao..",
                        "org.postgresql..",
                        "org.apache.ibatis..",
                        "com.baomidou..",
                        "java.sql..")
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
    void applicationFeatureSlicesAreFreeOfCycles() {
        slices().matching(ROOT + ".application.(*)..")
                .should()
                .beFreeOfCycles()
                .because("应用模块只能沿用例依赖方向组合，不能形成跨模块循环")
                .check(classes);
    }

    @Test
    void domainSlicesAreFreeOfCycles() {
        slices().matching(ROOT + ".domain.(*)..")
                .should()
                .beFreeOfCycles()
                .because("领域概念之间不应形成实现层面的循环依赖")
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
