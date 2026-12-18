package step.automation.packages;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.accessors.AbstractOrganizableObject;
import step.core.execution.ExecutionContext;
import step.core.execution.ExecutionEngineContext;
import step.core.execution.IgnoredDependencyParametersListener;
import step.core.execution.model.ExecutionNotice;
import step.core.execution.notices.ExecutionNoticeManager;
import step.core.execution.model.ExecutionParameters;
import step.core.plans.Plan;
import step.core.plugins.IgnoreDuringAutoDiscovery;
import step.core.plugins.Plugin;
import step.core.plugins.exceptions.PluginCriticalException;
import step.core.repositories.RepositoryObjectReference;
import step.engine.plugins.AbstractExecutionEnginePlugin;
import step.engine.plugins.FunctionPlugin;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static step.automation.packages.AutomationPackageLocks.*;
import static step.automation.packages.execution.RepositoryWithAutomationPackageSupport.AP_ID;
import static step.repositories.LocalRepository.getPlanId;

/**
 * This execution plugin is used to prevent the update of automation packages currently in use by execution
 * Read lock on the package is started at when initializing the execution and released when execution ends in finalizeExecutionContext
 * It must run before FunctionPlugin.initializeExecutionContext which create the cached accessor for keywords
 */
@IgnoreDuringAutoDiscovery
@Plugin(runsBefore = FunctionPlugin.class)
public class AutomationPackageExecutionPlugin extends AbstractExecutionEnginePlugin {

    private static final Logger logger = LoggerFactory.getLogger(AutomationPackageExecutionPlugin.class);
    private final AutomationPackageLocks automationPackageLocks;
    private final AutomationPackageAccessor automationPackageAccessor;
    private final File apResourceCacheRoot;
    private final AutomationPackageReaderRegistry automationPackageReaderRegistry;
    private final ExecutionNoticeManager executionNoticeManager;
    public static final String IGNORED_DEPENDENCY_PARAMETERS_NOTICE_TYPE_ID = "automation-package.dependency-parameters-ignored";
    private static final String EXECUTION_CONTEXT_LOCK_ID = "EXECUTION_CONTEXT_LOCK_ID";
    private static final String EXECUTION_CONTEXT_DEPENDENCY_LOCK_IDS = "EXECUTION_CONTEXT_DEPENDENCY_LOCK_IDS";

    public AutomationPackageExecutionPlugin(AutomationPackageLocks automationPackageLocks,
                                            AutomationPackageAccessor automationPackageAccessor,
                                            File apResourceCacheRoot,
                                            AutomationPackageReaderRegistry automationPackageReaderRegistry) {
        this(automationPackageLocks, automationPackageAccessor, apResourceCacheRoot, automationPackageReaderRegistry, null);
    }

    /**
     * @param executionNoticeManager shows the ignored dependency parameters as execution notices. {@code null} to log
     *                               them as warnings only
     */
    public AutomationPackageExecutionPlugin(AutomationPackageLocks automationPackageLocks,
                                            AutomationPackageAccessor automationPackageAccessor,
                                            File apResourceCacheRoot,
                                            AutomationPackageReaderRegistry automationPackageReaderRegistry,
                                            ExecutionNoticeManager executionNoticeManager) {
        this.automationPackageLocks = automationPackageLocks;
        this.automationPackageAccessor = automationPackageAccessor;
        this.apResourceCacheRoot = apResourceCacheRoot;
        this.automationPackageReaderRegistry = automationPackageReaderRegistry;
        this.executionNoticeManager = executionNoticeManager;
    }

    @Override
    public void initializeExecutionContext(ExecutionEngineContext executionEngineContext, ExecutionContext executionContext) {
        super.initializeExecutionContext(executionEngineContext, executionContext);
        executionContext.computeIfAbsent(AutomationPackageAccessor.class, k -> automationPackageAccessor);
        installApResourceProvider(executionContext);
        if (executionNoticeManager != null) {
            executionContext.put(IgnoredDependencyParametersListener.class, (context, automationPackageName, dependencyNames) ->
                executionNoticeManager.raiseNotice(context, new ExecutionNotice(IGNORED_DEPENDENCY_PARAMETERS_NOTICE_TYPE_ID, Map.of(
                    "automationPackage", Objects.requireNonNullElse(automationPackageName, "unknown"),
                    "dependencies", String.join(", ", dependencyNames)))));
        }
        AutomationPackageExecutionContext automationPackageExecutionContext = new AutomationPackageExecutionContext(executionContext);
        if (shouldLock(automationPackageExecutionContext)) {
            try {
                debugLog(automationPackageExecutionContext, "Trying to acquire read lock on automation package.");
                boolean locked = automationPackageLocks.tryReadLock(automationPackageExecutionContext.automationPackageId);
                if (!locked) {
                    debugLog(automationPackageExecutionContext, "Timeout while acquiring read lock on automation package.");
                    throw new PluginCriticalException("Timeout while acquiring lock on automation package with id " +
                        automationPackageExecutionContext.automationPackageId + ". This usually means that an update of this automation package is on-going and took more than the property " +
                        AUTOMATION_PACKAGE_READ_LOCK_TIMEOUT_SECS + " (default " + AUTOMATION_PACKAGE_READ_LOCK_TIMEOUT_SECS_DEFAULT + " seconds)");
                } else {
                    executionContext.put(EXECUTION_CONTEXT_LOCK_ID, automationPackageExecutionContext.automationPackageId);
                    debugLog(automationPackageExecutionContext, "Acquired read lock on automation package.");
                    lockDependencies(automationPackageExecutionContext);
                }
            } catch (InterruptedException e) {
                // The engine only finalizes the contexts it could create: the locks taken so far are released here
                releaseLocks(automationPackageExecutionContext);
                throw new PluginCriticalException("Thread interrupted while acquiring lock on automation package with id " + automationPackageExecutionContext.automationPackageId);
            } catch (PluginCriticalException e) {
                releaseLocks(automationPackageExecutionContext);
                throw e;
            }
        } else {
            if (logger.isDebugEnabled()) {
                logger.debug("No lock required for plan {}", automationPackageExecutionContext.planName);
            }
        }
    }

    /**
     * Takes the read locks of the automation package dependencies of the executed automation package, so that they
     * are not deleted during the execution. Only called once the executed automation package is locked: when its lock
     * is bypassed, the execution holding it also holds the locks of its dependencies.
     */
    private void lockDependencies(AutomationPackageExecutionContext automationPackageExecutionContext) throws InterruptedException {
        String automationPackageId = automationPackageExecutionContext.automationPackageId;
        AutomationPackage automationPackage = automationPackageAccessor.get(automationPackageId);
        if (automationPackage == null) {
            // Isolated executions deploy their packages in memory: there is nothing to lock in the main accessor
            return;
        }
        List<String> lockedDependencyIds = new ArrayList<>();
        automationPackageExecutionContext.context.put(EXECUTION_CONTEXT_DEPENDENCY_LOCK_IDS, lockedDependencyIds);
        for (String dependencyId : automationPackage.getAutomationPackageDependencyIds()) {
            if (automationPackageLocks.tryReadLock(dependencyId)) {
                lockedDependencyIds.add(dependencyId);
            } else {
                throw new PluginCriticalException("Timeout while acquiring lock on the automation package dependency with id " + dependencyId
                    + " of the automation package with id " + automationPackageId + ". This usually means that an update of this dependency is on-going and took more than the property " +
                    AUTOMATION_PACKAGE_READ_LOCK_TIMEOUT_SECS + " (default " + AUTOMATION_PACKAGE_READ_LOCK_TIMEOUT_SECS_DEFAULT + " seconds)");
            }
        }
        debugLog(automationPackageExecutionContext, "Acquired read locks on the automation package dependencies " + lockedDependencyIds + ".");
    }

    /**
     * Attaches the {@code apResource:} resolver to the execution context. The accessor is read lazily
     * from the context (for isolated executions it is the pushed isolated accessor, not the global
     * one). The archive reference (a {@code resource:} string) is resolved to a file through the
     * context's own {@link step.attachments.FileResolver}, and the concrete archive type is chosen by
     * the reader registry.
     */
    private void installApResourceProvider(ExecutionContext executionContext) {
        if (apResourceCacheRoot == null || automationPackageReaderRegistry == null) {
            return;
        }
        executionContext.setApResourceProvider(new AutomationPackageResourceProvider(
            apResourceCacheRoot,
            () -> executionContext.get(AutomationPackageAccessor.class),
            archiveReference -> executionContext.getFileResolver().resolve(archiveReference),
            file -> automationPackageReaderRegistry.getReaderForFile(file).createAutomationPackageArchive(file, null, null)));
    }

    @Override
    public void finalizeExecutionContext(ExecutionEngineContext executionEngineContext, ExecutionContext executionContext) {
        super.finalizeExecutionContext(executionEngineContext, executionContext);
        releaseLocks(new AutomationPackageExecutionContext(executionContext));
    }

    /**
     * Releases the read locks the execution holds, on the executed automation package and its dependencies, and
     * forgets them, so that they are released only once.
     */
    private void releaseLocks(AutomationPackageExecutionContext automationPackageExecutionContext) {
        ExecutionContext executionContext = automationPackageExecutionContext.context;
        Object dependencyLockIds = executionContext.get(EXECUTION_CONTEXT_DEPENDENCY_LOCK_IDS);
        if (dependencyLockIds instanceof List<?> lockedDependencyIds) {
            for (Object dependencyId : lockedDependencyIds) {
                automationPackageLocks.readUnlock((String) dependencyId);
            }
            debugLog(automationPackageExecutionContext, "Released read locks on the automation package dependencies " + lockedDependencyIds + ".");
            executionContext.remove(EXECUTION_CONTEXT_DEPENDENCY_LOCK_IDS);
        }
        Object lockId = executionContext.get(EXECUTION_CONTEXT_LOCK_ID);
        if (lockId instanceof String) {
            String automationPackageId = (String) lockId;
            try {
                automationPackageLocks.readUnlock(automationPackageId);
                debugLog(automationPackageExecutionContext, "Released read lock on automation package.");
            } catch (java.lang.IllegalMonitorStateException e) {
                //occurs whenever the lock was not acquired in execution start due to timeout
                debugLog(automationPackageExecutionContext, "No read lock to be released for automation package.");
            }
            executionContext.remove(EXECUTION_CONTEXT_LOCK_ID);
        }
    }

    private void debugLog(AutomationPackageExecutionContext apContext, String message) {
        if (logger.isDebugEnabled()) {
            logger.debug(message + " Id: " + apContext.automationPackageId + ", execution id: " +
                apContext.context.getExecutionId() + ",  plan: " + apContext.planName);
        }
    }

    /**
     * Extract automation package info from context, if the context is related to an AP, the automationPackageId
     * is set. The planName is resolved too but only used for debugging.
     */
    public static class AutomationPackageExecutionContext {
        public final String automationPackageId;
        public final String planName;
        public final ExecutionContext context;

        /**
         * Determine based on the execution context whether this execution relates to an automation package, and if it is, extracts the related AP ID and executed plan name.
         * The AP ID is then used by the caller to synchronize execution with AP updates.
         * Because we try to lock the executions as early as possible and that the paths are quite different between schedules,
         * single plans and AP executions, as well as between the different plan repositories,
         * we have different way to pass and retrieve the AP ID:
         * <ul><li>a custom field directly in the execution parameter</li>
         *  <li>an apID field in the repository parameter</li>
         *  <li>a custom field in the plan object referenced in the execution parameters</li>
         *  <li>lastly for local plan repository we fetch the plan from DB and check its custom fields too</li>
         *  </ul>
         *
         * @param context the execution context for which we want to extract the AP ID
         */
        public AutomationPackageExecutionContext(ExecutionContext context) {
            this.context = context;
            String apID = null;
            String resolvedPlanName = "unresolved";
            ExecutionParameters executionParameters = context.getExecutionParameters();
            if (executionParameters != null) {
                //Either it is already set in the execution parameters (which is the case for schedules deployed from AP)
                apID = (String) executionParameters.getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID);
                resolvedPlanName = (executionParameters.getPlan() != null) ?
                    executionParameters.getPlan().getAttribute(AbstractOrganizableObject.NAME) :
                    executionParameters.getDescription();
                if (apID == null) {
                    // Or it can be defined in the repository parameters (case for RepositoryWithAutomationPackageSupport)
                    RepositoryObjectReference repositoryObject = executionParameters.getRepositoryObject();
                    Map<String, String> repositoryParameters = (repositoryObject != null) ? repositoryObject.getRepositoryParameters() : null;
                    String repoParametersAppID = (repositoryParameters != null) ? repositoryParameters.get(AP_ID) : null;
                    if (repoParametersAppID != null) {
                        apID = repoParametersAppID;
                    } else {
                        //Or it can be set in plan which is already in the parameters (but the plan is usually only set after import)
                        if (executionParameters.getPlan() != null) {
                            apID = (String) executionParameters.getPlan().getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID);
                        } else if (repositoryObject != null &&
                            repositoryObject.getRepositoryID().equals(RepositoryObjectReference.LOCAL_REPOSITORY_ID) &&
                            repositoryParameters != null) {
                            //last chance if it's a local repo, we get the plan from the DB
                            String planId = getPlanId(repositoryParameters);
                            Plan plan = context.getPlanAccessor().get(planId);
                            if (plan != null) {
                                apID = (String) plan.getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID);
                                resolvedPlanName = plan.getAttribute(AbstractOrganizableObject.NAME);
                            }
                        }
                    }
                }
            }
            automationPackageId = apID;
            planName = resolvedPlanName;
        }
    }

    public boolean shouldLock(AutomationPackageExecutionContext automationPackageExecutionContext) {
        if (automationPackageExecutionContext.automationPackageId == null) {
            return false;
        } else {
            Object byPassId = automationPackageExecutionContext.context.getExecutionParameters().getCustomField(BYPASS_AUTOMATION_PACKAGE_LOCK_FOR_ID);
            if (byPassId == null) {
                return true;
            } else if (byPassId instanceof String) {
                //Bypass lock if same automation package is already locked
                return !automationPackageExecutionContext.automationPackageId.equals(byPassId);
            } else {
                throw new RuntimeException(BYPASS_AUTOMATION_PACKAGE_LOCK_FOR_ID + " is set in context but its value is not a string: " + byPassId);
            }
        }
    }

}
