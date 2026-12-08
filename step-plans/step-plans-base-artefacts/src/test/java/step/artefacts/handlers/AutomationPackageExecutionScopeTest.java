/*******************************************************************************
 * Copyright (C) 2026, exense GmbH
 *
 * This file is part of STEP
 *
 * STEP is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * STEP is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with STEP.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package step.artefacts.handlers;

import ch.exense.commons.app.Configuration;
import org.bson.types.ObjectId;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import step.artefacts.BaseArtefactPlugin;
import step.artefacts.CallPlan;
import step.artefacts.Sequence;
import step.artefacts.ThreadGroup;
import step.automation.packages.AutomationPackage;
import step.automation.packages.AutomationPackageDependencyInfo;
import step.automation.packages.AutomationPackageEntity;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.accessors.AbstractAccessor;
import step.core.accessors.AbstractOrganizableObject;
import step.core.accessors.InMemoryAccessor;
import step.core.artefacts.CheckArtefact;
import step.core.artefacts.reports.ReportNodeStatus;
import step.core.collections.inmemory.InMemoryCollection;
import step.core.dynamicbeans.DynamicBeanResolver;
import step.core.dynamicbeans.DynamicValue;
import step.core.dynamicbeans.DynamicValueResolver;
import step.core.execution.ExecutionContext;
import step.core.execution.ExecutionContextBindings;
import step.core.execution.ExecutionEngine;
import step.core.execution.ExecutionEngineContext;
import step.core.execution.IgnoredDependencyParametersListener;
import step.core.execution.OperationMode;
import step.core.plans.Plan;
import step.core.plans.builder.PlanBuilder;
import step.engine.plugins.AbstractExecutionEnginePlugin;
import step.expressions.ExpressionHandler;
import step.parameter.Parameter;
import step.parameter.ParameterManager;
import step.threadpool.ThreadPoolPlugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * The keywords and plans called by name are looked up in the current automation package, then in its dependencies.
 * The current automation package follows the called plans.
 */
public class AutomationPackageExecutionScopeTest {

    private static final String AP1 = new ObjectId().toHexString();
    private static final String AP_WITHOUT_DEPENDENCY = new ObjectId().toHexString();
    private static final String AP_WITH_TWO_DEPENDENCIES = new ObjectId().toHexString();
    private static final String DEPENDENCY_A = new ObjectId().toHexString();
    private static final String DEPENDENCY_B = new ObjectId().toHexString();

    // Each check records "<plan>@<automation package of the plan> current=<current automation package>"
    private final List<String> trace = Collections.synchronizedList(new ArrayList<>());
    private final List<String> ignoredParameterNotices = Collections.synchronizedList(new ArrayList<>());
    private ExecutionEngine executionEngine;

    @Before
    public void before() {
        TestAutomationPackageAccessor accessor = new TestAutomationPackageAccessor();
        accessor.save(automationPackage(AP1, "ap1", null, DEPENDENCY_A));
        accessor.save(automationPackage(AP_WITHOUT_DEPENDENCY, "apWithoutDependency", null));
        accessor.save(automationPackage(AP_WITH_TWO_DEPENDENCIES, "apWithTwoDependencies", null, DEPENDENCY_B, DEPENDENCY_A));
        accessor.save(automationPackage(DEPENDENCY_A, "dependencyA", new AutomationPackageDependencyInfo("mvn:g:a:1", null)));
        accessor.save(automationPackage(DEPENDENCY_B, "dependencyB", new AutomationPackageDependencyInfo("mvn:g:b:1", null)));
        InMemoryAccessor<Parameter> parameterAccessor = new InMemoryAccessor<>();
        Parameter dependencyParameter = new Parameter(null, "sharedParameter", "value", null);
        dependencyParameter.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, DEPENDENCY_A);
        dependencyParameter.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_DEPENDENCY, true);
        parameterAccessor.save(dependencyParameter);
        ParameterManager parameterManager = new ParameterManager(parameterAccessor, null, new Configuration(),
            new DynamicBeanResolver(new DynamicValueResolver(new ExpressionHandler())));
        IgnoredDependencyParametersListener listener = (context, automationPackageName, dependencyNames) ->
            ignoredParameterNotices.add(automationPackageName + " " + dependencyNames);

        executionEngine = ExecutionEngine.builder().withPlugin(new ThreadPoolPlugin()).withPlugin(new BaseArtefactPlugin())
            .withPlugin(new AutomationPackageTestPlugin(accessor, parameterManager, listener)).withOperationMode(OperationMode.CONTROLLER).build();

        // "Shared" exists in both dependencies and outside any automation package. The one of DEPENDENCY_A calls "Leaf"
        savePlan("Shared", DEPENDENCY_A, true, callPlan("Leaf"));
        savePlan("Shared", DEPENDENCY_B, true);
        savePlan("Shared", null, false);
        // "Leaf" exists in AP1 and in DEPENDENCY_A
        savePlan("Leaf", AP1, false);
        savePlan("Leaf", DEPENDENCY_A, true);
        // "Entry" of AP1 calls "Shared"
        savePlan("Entry", AP1, false, callPlan("Shared"));
    }

    @Test
    public void aPlanUsesTheDependenciesOfItsPackageAndTheCalledPlanItsOwnPackage() throws Exception {
        execute(rootPlan(AP1));

        // "Shared" of DEPENDENCY_A wins over the one without package. Within it, "Leaf" is looked up in DEPENDENCY_A,
        // not in AP1. Back in the root plan, AP1 is current again
        assertEquals(List.of(
            "root@" + AP1 + " current=" + AP1,
            "Shared@" + DEPENDENCY_A + " current=" + DEPENDENCY_A,
            "Leaf@" + DEPENDENCY_A + " current=" + DEPENDENCY_A,
            "root-end@" + AP1 + " current=" + AP1), trace);
    }

    @Test
    public void undeclaredDependenciesAreNeverUsed() throws Exception {
        execute(rootPlan(AP_WITHOUT_DEPENDENCY));
        assertEquals("Shared@null current=" + AP_WITHOUT_DEPENDENCY, trace.get(1));

        trace.clear();
        execute(rootPlan(null));
        assertEquals("Shared@null current=null", trace.get(1));
    }

    @Test
    public void dependenciesAreUsedInDeclarationOrder() throws Exception {
        execute(rootPlan(AP_WITH_TWO_DEPENDENCIES));
        assertEquals("Shared@" + DEPENDENCY_B + " current=" + DEPENDENCY_B, trace.get(1));
    }

    @Test
    public void parallelBranchesKeepTheirOwnCurrentPackage() throws Exception {
        ThreadGroup threadGroup = new ThreadGroup();
        threadGroup.setUsers(new DynamicValue<>(4));
        threadGroup.setIterations(new DynamicValue<>(3));
        Plan root = PlanBuilder.create().startBlock(threadGroup).add(callPlan("Shared")).add(check("branch", AP1)).endBlock().build();
        root.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, AP1);

        execute(root);

        assertEquals(trace.toString(), 12, trace.stream().filter(t -> t.equals("Shared@" + DEPENDENCY_A + " current=" + DEPENDENCY_A)).count());
        assertEquals(12, trace.stream().filter(t -> t.equals("Leaf@" + DEPENDENCY_A + " current=" + DEPENDENCY_A)).count());
        assertEquals(12, trace.stream().filter(t -> t.equals("branch@" + AP1 + " current=" + AP1)).count());
    }

    @Test
    public void theParametersOfTheDependenciesOfAnotherPackageAreReportedAsIgnored() throws Exception {
        // A plan without package calls "Entry" of AP1, twice: the parameters of DEPENDENCY_A are not available
        Plan root = PlanBuilder.create().startBlock(new Sequence()).add(callPlan("Entry")).add(callPlan("Entry")).endBlock().build();
        execute(root);
        // Reported once. The keywords and plans of the dependency are still used
        assertEquals(List.of("ap1 [dependencyA]"), ignoredParameterNotices);
        assertEquals(2, trace.stream().filter(t -> t.equals("Shared@" + DEPENDENCY_A + " current=" + DEPENDENCY_A)).count());

        // Starting from a plan of AP1, they are available: nothing is reported
        ignoredParameterNotices.clear();
        execute(rootPlan(AP1));
        assertEquals(List.of(), ignoredParameterNotices);
    }

    @After
    public void after() {
        executionEngine.close();
    }

    private void execute(Plan root) throws Exception {
        assertEquals(ReportNodeStatus.PASSED, executionEngine.execute(root).waitForExecutionToTerminate().getResult());
    }

    private Plan rootPlan(String automationPackageId) {
        Plan root = PlanBuilder.create().startBlock(new Sequence())
            .add(check("root", automationPackageId))
            .add(callPlan("Shared"))
            .add(check("root-end", automationPackageId))
            .endBlock().build();
        if (automationPackageId != null) {
            root.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, automationPackageId);
        }
        return root;
    }

    private void savePlan(String name, String automationPackageId, boolean dependency, CallPlan... calls) {
        PlanBuilder builder = PlanBuilder.create().startBlock(new Sequence()).add(check(name, automationPackageId));
        for (CallPlan call : calls) {
            builder.add(call);
        }
        Plan plan = builder.endBlock().build();
        plan.addAttribute(AbstractOrganizableObject.NAME, name);
        if (automationPackageId != null) {
            plan.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, automationPackageId);
        }
        if (dependency) {
            plan.addCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_DEPENDENCY, true);
        }
        executionEngine.getExecutionEngineContext().getPlanAccessor().save(plan);
    }

    private CheckArtefact check(String planName, String automationPackageId) {
        return new CheckArtefact(c -> {
            Map<String, Object> bindings = ExecutionContextBindings.get(c);
            trace.add(planName + "@" + automationPackageId + " current=" + bindings.get(ExecutionContextBindings.BINDING_AP));
            c.getCurrentReportNode().setStatus(ReportNodeStatus.PASSED);
        });
    }

    private static CallPlan callPlan(String name) {
        CallPlan callPlan = new CallPlan();
        callPlan.setSelectionAttributes(new DynamicValue<>("{\"name\":\"" + name + "\"}"));
        return callPlan;
    }

    private static AutomationPackage automationPackage(String id, String name, AutomationPackageDependencyInfo dependencyInfo, String... dependencyIds) {
        AutomationPackage automationPackage = new AutomationPackage();
        automationPackage.setId(new ObjectId(id));
        automationPackage.addAttribute(AbstractOrganizableObject.NAME, name);
        automationPackage.setDependencyInfo(dependencyInfo);
        automationPackage.setDependencyAutomationPackageIds(List.of(dependencyIds));
        return automationPackage;
    }

    /**
     * Gives the executions what the automation package and parameter plugins give them
     */
    private static class AutomationPackageTestPlugin extends AbstractExecutionEnginePlugin {

        private final AutomationPackageAccessor accessor;
        private final ParameterManager parameterManager;
        private final IgnoredDependencyParametersListener listener;

        AutomationPackageTestPlugin(AutomationPackageAccessor accessor, ParameterManager parameterManager, IgnoredDependencyParametersListener listener) {
            this.accessor = accessor;
            this.parameterManager = parameterManager;
            this.listener = listener;
        }

        @Override
        public void initializeExecutionContext(ExecutionEngineContext executionEngineContext, ExecutionContext executionContext) {
            executionContext.put(AutomationPackageAccessor.class, accessor);
            executionContext.put(ParameterManager.class, parameterManager);
            executionContext.put(IgnoredDependencyParametersListener.class, listener);
        }
    }

    private static class TestAutomationPackageAccessor extends AbstractAccessor<AutomationPackage> implements AutomationPackageAccessor {

        TestAutomationPackageAccessor() {
            super(new InMemoryCollection<>());
        }

        @Override
        public List<AutomationPackage> findByAutomationPackageResource(String resourceString) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<AutomationPackage> findByLibraryResource(String resourceString) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<AutomationPackage> findDependencies(AutomationPackageDependencyInfo dependencyInfo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<AutomationPackage> findConsumersOfDependency(ObjectId dependencyAutomationPackageId) {
            throw new UnsupportedOperationException();
        }
    }
}
