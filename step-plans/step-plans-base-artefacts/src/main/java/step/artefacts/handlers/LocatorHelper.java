package step.artefacts.handlers;

import step.automation.packages.AutomationPackageEntity;
import step.commons.activation.Activator;
import step.commons.activation.Expression;
import step.core.accessors.AbstractOrganizableObject;
import step.core.execution.ExecutionContextBindings;
import step.functions.EvaluationExpression;

import javax.script.SimpleBindings;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class LocatorHelper {
    /**
     * Reorders and filters entities according to the current automation package and activation expression
     */
    public static <T extends AbstractOrganizableObject> List<T> prioritizeAndFilterApEntities(List<T> entities, Map<String, Object> bindings, boolean bypassActivation) {
        // Order of the result: entities of the current AP, entities of its dependencies in declaration order, entities
        // activated explicitly, other entities
        List<T> entitiesFromSameAP = new ArrayList<>();
        List<T> entitiesFromDependencies = new ArrayList<>();
        List<T> entitiesActivatedExplicitly = new ArrayList<>();
        List<T> entitiesWithLowerPriority = new ArrayList<>();
        String planApId = (bindings != null) ? (String) bindings.get(ExecutionContextBindings.BINDING_AP) : null;
        List<String> dependencyApIds = getDependencyApIds(bindings);
        for (T entity : entities) {
            String entityApId = entity.getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, String.class);
            // If we're executing a plan belonging to an AP, any matching entity from the same AP as the priority
            // activation expression is not checked since all entity from the AP have the same activation expression, it should
            // not impact the selection. The entity found ends the search: the entities after it are not returned
            if (planApId != null && Objects.equals(entityApId, planApId)) {
                entitiesFromSameAP.add(entity);
                break;
            }
            // The entities of an AP dependency are only selected if the current AP declares it
            if (AutomationPackageEntity.isDependencyEntity(entity)) {
                // Immutable lists reject a null id
                if (entityApId != null && dependencyApIds.contains(entityApId)) {
                    entitiesFromDependencies.add(entity);
                }
                continue;
            }
            if (!bypassActivation && evaluationExpressionIsDefined(entity)) {
                if (isActivated(bindings, entity)) {
                    entitiesActivatedExplicitly.add(entity);
                }
            } else {
                entitiesWithLowerPriority.add(entity);
            }
        }
        // List.sort is stable: the entities of the same dependency keep their order
        entitiesFromDependencies.sort(Comparator.comparingInt(entity ->
            dependencyApIds.indexOf(entity.getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, String.class))));

        List<T> orderedEntities = new ArrayList<>();
        orderedEntities.addAll(entitiesFromSameAP);
        orderedEntities.addAll(entitiesFromDependencies);
        orderedEntities.addAll(entitiesActivatedExplicitly);
        orderedEntities.addAll(entitiesWithLowerPriority);
        return orderedEntities;
    }

    @SuppressWarnings("unchecked")
    private static List<String> getDependencyApIds(Map<String, Object> bindings) {
        Object dependencyApIds = (bindings != null) ? bindings.get(ExecutionContextBindings.BINDING_AP_DEPENDENCIES) : null;
        return (dependencyApIds instanceof List) ? (List<String>) dependencyApIds : List.of();
    }

    public static <T extends AbstractOrganizableObject> boolean evaluationExpressionIsDefined(T entity) {
        return (entity instanceof EvaluationExpression && ((EvaluationExpression) entity).getActivationExpression() != null);
    }

    public static <T extends AbstractOrganizableObject> boolean isActivated(Map<String, Object> bindings, T entity) {
        if (evaluationExpressionIsDefined(entity)) {
            Expression activationExpression = ((EvaluationExpression) entity).getActivationExpression();
            return Activator.evaluateActivationExpression(bindings == null ? null : new SimpleBindings(bindings), activationExpression, Activator.DEFAULT_SCRIPT_ENGINE);
        } else {
            return true;
        }
    }
}
