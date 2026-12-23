package com.zhuxing.cskb.boot.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.junit.jupiter.api.Assertions.*;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

class ArchitectureTest {
    static final ArchRule PURE_DOMAIN =
            noClasses()
                    .that()
                    .resideInAPackage("..domain..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(
                            "org.springframework..",
                            "jakarta..",
                            "com.baomidou..",
                            "org.apache.ibatis..",
                            "..infrastructure..",
                            "..application..",
                            "..api..");
    static final ArchRule CONTROLLER_BOUNDARY =
            noClasses()
                    .that()
                    .haveSimpleNameEndingWith("Controller")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage("..infrastructure..")
                    .allowEmptyShould(true);

    private JavaClasses production() {
        JavaClasses classes =
                new ClassFileImporter()
                        .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("com.zhuxing.cskb");
        assertFalse(classes.isEmpty(), "Architecture scan must include production classes");
        assertTrue(
                classes.stream()
                        .anyMatch(
                                type ->
                                        type.getPackageName()
                                                .startsWith("com.zhuxing.cskb.knowledge.")),
                "Architecture scan must include the knowledge application module");
        return classes;
    }

    @Test
    void domainIsIndependentAndModuleGraphHasNoCycles() {
        var classes = production();
        PURE_DOMAIN.check(classes);
        CONTROLLER_BOUNDARY.check(classes);
        slices().matching("com.zhuxing.cskb.(*)..").should().beFreeOfCycles().check(classes);
        for (var origin : classes) {
            String owner = module(origin.getPackageName());
            for (var dependency : origin.getDirectDependenciesFromSelf()) {
                var target = dependency.getTargetClass();
                String other = module(target.getPackageName());
                if (other.isEmpty()
                        || owner.equals(other)
                        || owner.equals("boot")
                        || other.equals("common")) continue;
                boolean platformAdapter =
                        other.equals("platform")
                                && origin.getPackageName().contains(".infrastructure");
                boolean publicApi =
                        target.getPackageName().startsWith("com.zhuxing.cskb." + other + ".api");
                boolean aiPort =
                        owner.equals("aiclient")
                                && (target.getName()
                                                .equals(
                                                        "com.zhuxing.cskb.conversation.application.gateway.RetrievalGateway")
                                        || target.getName()
                                                .startsWith(
                                                        "com.zhuxing.cskb.conversation.application.gateway.RetrievalGateway$")
                                        || target.getName()
                                                .equals(
                                                        "com.zhuxing.cskb.conversation.application.gateway.AiGenerationGateway")
                                        || target.getName()
                                                .startsWith(
                                                        "com.zhuxing.cskb.conversation.application.gateway.AiGenerationGateway$"));
                assertTrue(platformAdapter || publicApi || aiPort, dependency.getDescription());
            }
        }
    }

    @Test
    void intentionalDomainSpringImportIsRejected() {
        var invalid = new ClassFileImporter().importPackages("architecturefixture.domain");
        assertThrows(AssertionError.class, () -> PURE_DOMAIN.check(invalid));
    }

    @Test
    void intentionalControllerMapperCallIsRejected() {
        var invalid = new ClassFileImporter().importPackages("architecturefixture");
        assertThrows(AssertionError.class, () -> CONTROLLER_BOUNDARY.check(invalid));
    }

    private String module(String pkg) {
        if (!pkg.startsWith("com.zhuxing.cskb.")) return "";
        return pkg.substring("com.zhuxing.cskb.".length()).split("\\.")[0];
    }
}
