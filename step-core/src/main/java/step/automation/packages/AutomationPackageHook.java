package step.automation.packages;

import org.bson.types.ObjectId;
import step.core.AbstractStepContext;
import step.core.accessors.AbstractOrganizableObject;
import step.core.objectenricher.EnricheableObject;
import step.core.objectenricher.ObjectPredicate;
import step.core.repositories.ImportResult;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public interface AutomationPackageHook<T> {

    /**
     * @return true if the entities of this hook are also deployed for automation package dependencies. The entities of
     * the other hooks (schedules, alerting rules...) are not supported for dependencies and are ignored
     */
    default boolean isSupportedForDependencies() {
        return false;
    }

    default void onMainAutomationPackageManagerCreate(Map<String, Object> extensions) {
    }

    default void onIsolatedAutomationPackageManagerCreate(Map<String, Object> extensions) {
    }

    default void onLocalAutomationPackageManagerCreate(Map<String, Object> extensions) {
        onMainAutomationPackageManagerCreate(extensions);
    }

    /**
     * On reading the additional fields in yaml representation (additional data should be stored in AutomationPackageContent)
     */
    default void onAdditionalDataRead(String fieldName,
                                      List<?> yamlData,
                                      AutomationPackageContent targetContent) {
        // by default, just copy the yaml objects to automation package content
        targetContent.addToAdditionalData(fieldName, yamlData);
    }

    /**
     * On preparing the staging to be later persisted in DB (objects should be added to targetStaging)
     */
    default void onPrepareStaging(String fieldName,
                                  AutomationPackageContext apContext,
                                  AutomationPackageContent apContent,
                                  List<?> objects,
                                  AutomationPackage oldPackage,
                                  AutomationPackageStaging targetStaging, ObjectPredicate objectPredicate) {
        // by default, we simply put the objects to staging after applying the enriches
        objects.stream().filter(o -> o instanceof EnricheableObject).forEach(o -> {
            apContext.getEnricher().accept((EnricheableObject) o);
        });
        targetStaging.addAdditionalObjects(fieldName, objects);
    }

    /**
     * Create the entities (taken from previously prepared staging) in database
     */
    default void onCreate(List<? extends T> entities, AutomationPackageContext context) {
        for (T entity : entities) {
            if (entity instanceof EnricheableObject) {
                context.getEnricher().accept((EnricheableObject) entity);
            }
        }
    }

    /**
     * Delete the entities from database
     */
    default void onDelete(AutomationPackage automationPackage, AutomationPackageContext context) {
    }

    /**
     * Prepare execution context before isolated execution
     */
    default void beforeIsolatedExecution(AutomationPackage automationPackage, AbstractStepContext executionContext, Map<String, Object> apManagerExtensions, ImportResult importResult) {

    }

    /**
     * Returns the map of database entities managed by this hook
     */
    default Map<String, List<? extends AbstractOrganizableObject>> getEntitiesForAutomationPackage(ObjectId automationPackageId, AutomationPackageContext automationPackageContext) {
        return new HashMap<>();
    }
}
