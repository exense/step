package step.core.plans;

import step.artefacts.CallPlan;
import step.artefacts.handlers.PlanLocator;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.accessors.Accessor;
import step.core.entities.Entity;
import step.core.entities.EntityConstants;
import step.core.entities.EntityManager;
import step.core.execution.ExecutionContextBindings;

import java.util.Map;
import java.util.function.Supplier;

public class PlanEntity extends Entity<Plan, Accessor<Plan>> {

    /**
     * @param automationPackageAccessorSupplier gives the automation package accessor, {@code null} if there is none.
     *                                          References are resolved as during an execution: in the automation
     *                                          package of the visited entity and the dependencies of it
     */
    public PlanEntity(Accessor<Plan> accessor, PlanLocator planLocator, EntityManager entityManager,
                      Supplier<AutomationPackageAccessor> automationPackageAccessorSupplier) {
        super(EntityConstants.plans, accessor, Plan.class);
        entityManager.addDependencyTreeVisitorHook((entity, context) -> {
            // Only apply the logic for CallPlan artifacts
            if (entity instanceof CallPlan) {
                CallPlan callPlan = (CallPlan) entity;
                Map<String, Object> bindings = ExecutionContextBindings.ofAutomationPackageEntity(context.getVisitedEntity(),
                    automationPackageAccessorSupplier.get());
                switch (context.getVisitMode()) {
                    case RECURSIVE:
                        // In recursive mode, we recursively visit the resolved plan. If multiple plans match, the one with the highest priority is chosen
                        try {
                            Plan plan = planLocator.selectPlanNotNull(callPlan, context.getObjectPredicate(), bindings);
                            context.visitEntity(EntityConstants.plans, plan.getId().toString());
                        } catch (PlanLocator.PlanLocatorException ex) {
                            context.getVisitor().onWarning(ex.getMessage());
                        }
                        break;
                    case RESOLVE_ALL:
                        // In resolve ALL mode, we resolve all matching plans but do not visit recursively
                        planLocator.getMatchingPlans(callPlan, context.getObjectPredicate(), bindings).forEach(p -> {
                            context.onResolvedEntity(EntityConstants.plans, p.getId().toHexString(), p);
                        });
                        break;
                }
            }
        });
    }
}
