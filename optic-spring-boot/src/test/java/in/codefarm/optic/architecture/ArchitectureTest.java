package in.codefarm.optic.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Dependency rules from LLD §3.1.
 *
 * <p>Rules allow an empty "should" because the packages they guard are filled in by later milestones. "Nothing
 * depends on optic-sample-app" is enforced by the Gradle module graph, not here.
 */
@AnalyzeClasses(packages = "in.codefarm.optic", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    private static final String[] CORE_PACKAGES = {
        "in.codefarm.optic.model..",
        "in.codefarm.optic.store..",
        "in.codefarm.optic.collect..",
        "in.codefarm.optic.histogram..",
        "in.codefarm.optic.instance..",
        "in.codefarm.optic.query..",
        "in.codefarm.optic.api.."
    };

    @ArchTest
    static final ArchRule coreHasNoWebThymeleafOrBootAutoconfigure = noClasses()
            .that()
            .resideInAnyPackage(CORE_PACKAGES)
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "org.springframework.web..",
                    "org.springframework.http..",
                    "org.thymeleaf..",
                    "org.springframework.boot.autoconfigure..",
                    "in.codefarm.optic.autoconfigure..",
                    "in.codefarm.optic.ui..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule uiTalksOnlyToQueryLayer = noClasses()
            .that()
            .resideInAPackage("in.codefarm.optic.ui..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "in.codefarm.optic.store..",
                    "in.codefarm.optic.collect..",
                    "in.codefarm.optic.instance..",
                    "in.codefarm.optic.api..",
                    "in.codefarm.optic.autoconfigure..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule collectDoesNotDependOnQuery = noClasses()
            .that()
            .resideInAPackage("in.codefarm.optic.collect..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("in.codefarm.optic.query..", "in.codefarm.optic.store.memory..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule queryDoesNotDependOnCollect = noClasses()
            .that()
            .resideInAPackage("in.codefarm.optic.query..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("in.codefarm.optic.collect..", "in.codefarm.optic.store.memory..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule memoryStoresDependOnlyOnSpiAndModel = noClasses()
            .that()
            .resideInAPackage("in.codefarm.optic.store.memory..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "in.codefarm.optic.collect..",
                    "in.codefarm.optic.query..",
                    "in.codefarm.optic.instance..",
                    "in.codefarm.optic.api..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule storeSpiDoesNotDependOnImplementations = noClasses()
            .that()
            .resideInAPackage("in.codefarm.optic.store.spi..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("in.codefarm.optic.store.memory..")
            .allowEmptyShould(true);
}
