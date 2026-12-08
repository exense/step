package step.functions.accessor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.artefacts.CallFunction;
import step.artefacts.handlers.FunctionLocator;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.accessors.AbstractOrganizableObject;
import step.core.accessors.Accessor;
import step.core.entities.Entity;
import step.core.entities.EntityConstants;
import step.core.entities.EntityManager;
import step.core.execution.ExecutionContextBindings;
import step.functions.Function;

import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Supplier;

public class FunctionEntity extends Entity<Function, Accessor<Function>> {

    private static final Logger logger = LoggerFactory.getLogger(FunctionEntity.class);

    /**
     * @param automationPackageAccessorSupplier gives the automation package accessor, {@code null} if there is none.
     *                                          References are resolved as during an execution: in the automation
     *                                          package of the visited entity and the dependencies of it
     */
    public FunctionEntity(Accessor<Function> accessor, FunctionLocator functionLocator, EntityManager entityManager,
                          Supplier<AutomationPackageAccessor> automationPackageAccessorSupplier) {
        super(EntityConstants.functions, accessor, Function.class);
        entityManager.addDependencyTreeVisitorHook((t, context) -> {
            //Only apply logic is the entity is a CallFunction
            if (t instanceof CallFunction) {
                CallFunction callFunction = (CallFunction) t;
                Map<String, Object> bindings = ExecutionContextBindings.ofAutomationPackageEntity(context.getVisitedEntity(),
                    automationPackageAccessorSupplier.get());
                switch (context.getVisitMode()) {
                    case RECURSIVE:
                        //In recursive mode we visit the resolved entity recursively (the highest priority is chosen if multiple entity matches)
                        try {
                            Function function = functionLocator.getFunction(callFunction, context.getObjectPredicate(),
                                bindings);
                            context.visitEntity(EntityConstants.functions, function.getId().toString());
                        } catch (NoSuchElementException e) {
                            context.getVisitor().onWarning("The keyword referenced by the call keyword artefact '" + (callFunction).getAttribute(AbstractOrganizableObject.NAME) + "' could not be found");
                        }
                        break;
                    case RESOLVE_ALL:
                        //In resolve All mode we resolve all matching entities but do not visit recursively
                        functionLocator.getMatchingFunctions(callFunction, context.getObjectPredicate(), bindings).forEach(f -> {
                            context.onResolvedEntity(EntityConstants.functions, f.getId().toHexString(), f);
                        });
                        break;
                }
            }
        });
    }
}
