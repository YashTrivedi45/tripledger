package app.tripledger.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Executable version of the architecture rules in docs/ARCHITECTURE.md §3.2 and §9. A failing rule here means a
 * design boundary was crossed; fix the design, do not weaken the rule.
 */
@AnalyzeClasses(packages = "app.tripledger", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureRulesTest {

    /** Domain code is plain Java: no framework, persistence or web types. */
    @ArchTest
    static final ArchRule domainIsFrameworkFree = noClasses()
            .that()
            .resideInAPackage("app.tripledger..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "io.quarkus..",
                    "jakarta.ws.rs..",
                    "jakarta.enterprise..",
                    "jakarta.inject..",
                    "com.mongodb..",
                    "org.bson..",
                    "io.vertx..",
                    "com.fasterxml.jackson..")
            .allowEmptyShould(true)
            .because("domain rules must be testable without a container and portable across services");

    /** Inner layers never depend on outer layers. */
    @ArchTest
    static final ArchRule domainDoesNotDependOnOuterLayers = noClasses()
            .that()
            .resideInAPackage("app.tripledger..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "app.tripledger..api..", "app.tripledger..application..", "app.tripledger..infrastructure..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule applicationDoesNotDependOnApi = noClasses()
            .that()
            .resideInAPackage("app.tripledger..application..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("app.tripledger..api..")
            .allowEmptyShould(true);

    /**
     * Modules talk to each other only through their {@code application} layer (use cases / facades), never through
     * another module's domain, infrastructure or api packages.
     */
    @ArchTest
    static final ArchRule modulesOnlyUseEachOthersApplicationLayer = classes()
            .that()
            .resideInAPackage("app.tripledger..")
            .should(new ArchCondition<JavaClass>("use other modules only through their application layer") {
                @Override
                public void check(JavaClass origin, ConditionEvents events) {
                    String own = moduleOf(origin.getPackageName());
                    for (Dependency d : origin.getDirectDependenciesFromSelf()) {
                        String target = d.getTargetClass().getPackageName();
                        String targetModule = moduleOf(target);
                        if (targetModule != null
                                && !targetModule.equals(own)
                                && MODULE_INTERNALS.matcher(target).matches()) {
                            events.add(SimpleConditionEvent.violated(d, d.getDescription()));
                        }
                    }
                }
            })
            .allowEmptyShould(true);

    private static final Pattern MODULE = Pattern.compile("^app\\.tripledger\\.([a-z]+)(\\..*)?$");
    private static final Pattern MODULE_INTERNALS =
            Pattern.compile("^app\\.tripledger\\.[a-z]+\\.(domain|infrastructure|api)(\\..*)?$");

    private static String moduleOf(String packageName) {
        Matcher m = MODULE.matcher(packageName);
        return m.matches() ? m.group(1) : null;
    }

    /**
     * MongoDB transactions go through {@code @MongoTransactional} and {@code MongoTx} only. JTA {@code @Transactional}
     * would commit Mongo in an afterCompletion callback that swallows commit failures, and Panache repositories
     * bypass the transaction's session.
     */
    @ArchTest
    static final ArchRule mongoAccessGoesThroughMongoTx = noClasses()
            .that()
            .resideInAPackage("app.tripledger..")
            .should()
            .dependOnClassesThat()
            .haveFullyQualifiedName("jakarta.transaction.Transactional")
            .orShould()
            .dependOnClassesThat()
            .haveNameMatching("io\\.quarkus\\.mongodb\\.panache\\.(PanacheMongo|reactive).*")
            .allowEmptyShould(true);

    /** The AI module may propose, never post: it must not touch finance internals. */
    @ArchTest
    static final ArchRule aiCannotTouchFinanceInternals = noClasses()
            .that()
            .resideInAPackage("app.tripledger.ai..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("app.tripledger.finance.domain..", "app.tripledger.finance.infrastructure..")
            .allowEmptyShould(true);

    /** Money is never a binary floating-point number. */
    @ArchTest
    static final ArchRule noFloatingPointFields = fields().that()
            .areDeclaredInClassesThat()
            .resideInAnyPackage(
                    "app.tripledger.finance..", "app.tripledger.payment..", "app.tripledger.platform.money..")
            .should()
            .notHaveRawType(double.class)
            .andShould()
            .notHaveRawType(float.class)
            .andShould()
            .notHaveRawType(Double.class)
            .andShould()
            .notHaveRawType(Float.class)
            .allowEmptyShould(true)
            .because("monetary values must use BigDecimal / Money");

    /** Modules must not reach into the deployable app module. */
    @ArchTest
    static final ArchRule nothingDependsOnApp = noClasses()
            .that()
            .resideOutsideOfPackage("app.tripledger.app..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("app.tripledger.app..")
            .allowEmptyShould(true);
}
