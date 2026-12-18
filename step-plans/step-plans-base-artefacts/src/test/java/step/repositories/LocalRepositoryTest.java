package step.repositories;

import org.bson.types.ObjectId;
import org.junit.Test;
import org.mockito.Mockito;
import step.artefacts.CallPlan;
import step.automation.packages.AutomationPackage;
import step.automation.packages.AutomationPackageEntity;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.AbstractContext;
import step.core.accessors.AbstractOrganizableObject;
import step.core.dynamicbeans.DynamicValue;
import step.core.plans.InMemoryPlanAccessor;
import step.core.plans.Plan;
import step.core.plans.builder.PlanBuilder;
import step.core.repositories.RepositoryObjectReference;
import step.core.repositories.TestRunStatus;
import step.expressions.ExpressionHandler;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static step.planbuilder.BaseArtefacts.testCase;
import static step.planbuilder.BaseArtefacts.testSet;

public class LocalRepositoryTest {

    private static final String AP = new ObjectId().toHexString();
    private static final String DEPENDENCY = new ObjectId().toHexString();

    @Test
    public void theTestSetOverviewListsThePlansCalledInTheDependencies() throws Exception {
        InMemoryPlanAccessor planAccessor = new InMemoryPlanAccessor();
        Plan dependencyPlan = PlanBuilder.create().startBlock(testCase("DependencyTestCase")).endBlock().build();
        dependencyPlan.addAttribute(AbstractOrganizableObject.NAME, "DependencyPlan");
        dependencyPlan.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, DEPENDENCY);
        dependencyPlan.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_DEPENDENCY, true);
        planAccessor.save(dependencyPlan);

        Plan testSetPlan = PlanBuilder.create().startBlock(testSet("TestSet")).add(callPlan("DependencyPlan")).endBlock().build();
        testSetPlan.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, AP);
        planAccessor.save(testSetPlan);

        AutomationPackage automationPackage = new AutomationPackage();
        automationPackage.setId(new ObjectId(AP));
        automationPackage.setAutomationPackageDependencyIds(List.of(DEPENDENCY));
        AutomationPackageAccessor automationPackageAccessor = Mockito.mock(AutomationPackageAccessor.class);
        Mockito.when(automationPackageAccessor.get(AP)).thenReturn(automationPackage);
        AbstractContext lookupContext = new AbstractContext() {
        };
        lookupContext.put(AutomationPackageAccessor.class, automationPackageAccessor);

        Map<String, String> repositoryParameters = Map.of(RepositoryObjectReference.PLAN_ID, testSetPlan.getId().toHexString());
        try (ExpressionHandler expressionHandler = new ExpressionHandler()) {
            LocalRepository repository = new LocalRepository(planAccessor, expressionHandler, lookupContext);
            List<TestRunStatus> runs = repository.getTestSetStatusOverview(repositoryParameters, o -> true, null).getRuns();
            assertEquals(List.of("DependencyTestCase"), runs.stream().map(TestRunStatus::getTestplanName).toList());

            // Without the automation package of the test set, the plans of the dependencies are not selected
            LocalRepository withoutLookupContext = new LocalRepository(planAccessor, expressionHandler, null);
            assertThrows(NoSuchElementException.class,
                () -> withoutLookupContext.getTestSetStatusOverview(repositoryParameters, o -> true, null));
        }
    }

    private static CallPlan callPlan(String name) {
        CallPlan callPlan = new CallPlan();
        callPlan.setSelectionAttributes(new DynamicValue<>("{\"name\":\"" + name + "\"}"));
        return callPlan;
    }
}
