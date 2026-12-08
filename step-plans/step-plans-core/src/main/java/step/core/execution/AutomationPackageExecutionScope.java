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
package step.core.execution;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.automation.packages.AutomationPackage;
import step.automation.packages.AutomationPackageEntity;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.accessors.AbstractIdentifiableObject;
import step.core.accessors.AbstractOrganizableObject;
import step.core.artefacts.reports.ReportNode;
import step.core.plans.Plan;
import step.parameter.ParameterManager;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks the current automation package of an execution, and the dependencies it may use.
 * <p>
 * The current automation package is the one of the running plan or composite keyword. When the execution enters a
 * plan or a composite keyword of an automation package, its id is stored as a variable of the report node of the call
 * (CallPlan or CallFunction). Variables are scoped to the subtree of their report node, so the current automation
 * package goes back to the caller's one after the call, also in parallel branches. A plan or composite keyword without
 * automation package keeps the caller's one. Without such a variable, the current automation package is the one of
 * the executed plan.
 */
public class AutomationPackageExecutionScope {

    /**
     * Variable holding the id of the current automation package
     */
    public static final String CURRENT_AUTOMATION_PACKAGE_VARIABLE = "#currentAutomationPackageId";

    private static final Logger logger = LoggerFactory.getLogger(AutomationPackageExecutionScope.class);

    private final ExecutionContext context;
    private final Map<String, List<String>> dependencyIdsByAutomationPackageId = new ConcurrentHashMap<>();
    private final Set<String> automationPackagesCheckedForIgnoredParameters = ConcurrentHashMap.newKeySet();

    private AutomationPackageExecutionScope(ExecutionContext context) {
        this.context = context;
    }

    /**
     * @return the scope of the given execution, created on first use
     */
    public static AutomationPackageExecutionScope of(ExecutionContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return context.computeIfAbsent(AutomationPackageExecutionScope.class, k -> new AutomationPackageExecutionScope(context));
    }

    /**
     * Makes the automation package of the given plan or composite keyword current for the subtree of the given report
     * node. Does nothing if the entity belongs to no automation package: the caller's one stays current.
     * <p>
     * If it is not the automation package of the executed plan, the parameters of its dependencies are not available
     * (see {@link IgnoredDependencyParametersListener}), which is reported the first time.
     *
     * @param context the execution context
     * @param node    the report node of the call
     * @param entity  the called plan or composite keyword
     */
    public static void enter(ExecutionContext context, ReportNode node, AbstractIdentifiableObject entity) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(node, "node must not be null");
        Objects.requireNonNull(entity, "entity must not be null");
        String automationPackageId = entity.getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, String.class);
        if (automationPackageId != null) {
            context.getVariablesManager().putVariable(node, CURRENT_AUTOMATION_PACKAGE_VARIABLE, automationPackageId);
            if (!automationPackageId.equals(getExecutedPlanAutomationPackageId(context))) {
                of(context).reportIgnoredDependencyParameters(automationPackageId);
            }
        }
    }

    private static String getExecutedPlanAutomationPackageId(ExecutionContext context) {
        Plan plan = context.getPlan();
        return plan == null ? null : plan.getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, String.class);
    }

    /**
     * @param context the execution context
     * @return the id of the current automation package at the current report node, {@code null} if none
     */
    public static String getCurrentAutomationPackageId(ExecutionContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.getCurrentReportNode() != null) {
            Object current = context.getVariablesManager().getVariable(CURRENT_AUTOMATION_PACKAGE_VARIABLE);
            if (current instanceof String automationPackageId) {
                return automationPackageId;
            }
        }
        return getExecutedPlanAutomationPackageId(context);
    }

    /**
     * Read once per execution and automation package: a change of the dependencies during the execution is not seen.
     *
     * @param automationPackageId the id of an automation package
     * @return the ids of its automation package dependencies, in declaration order. Empty if the automation package is
     * unknown, or if the execution has no automation package accessor
     */
    public List<String> getDependencyIds(String automationPackageId) {
        Objects.requireNonNull(automationPackageId, "automationPackageId must not be null");
        return dependencyIdsByAutomationPackageId.computeIfAbsent(automationPackageId, this::readDependencyIds);
    }

    private List<String> readDependencyIds(String automationPackageId) {
        AutomationPackageAccessor accessor = context.get(AutomationPackageAccessor.class);
        if (accessor == null) {
            return List.of();
        }
        AutomationPackage automationPackage = accessor.get(automationPackageId);
        return automationPackage == null ? List.of() : List.copyOf(automationPackage.getAutomationPackageDependencyIds());
    }

    /**
     * Reports, once per automation package, its dependencies having parameters, except the dependencies of the
     * executed plan's automation package: their parameters are available.
     */
    private void reportIgnoredDependencyParameters(String automationPackageId) {
        if (!automationPackagesCheckedForIgnoredParameters.add(automationPackageId)) {
            return;
        }
        String executedPlanAutomationPackageId = getExecutedPlanAutomationPackageId(context);
        List<String> availableDependencyIds = executedPlanAutomationPackageId == null ? List.of() : getDependencyIds(executedPlanAutomationPackageId);
        List<String> ignoredDependencyNames = getDependencyIds(automationPackageId).stream()
            .filter(dependencyId -> !availableDependencyIds.contains(dependencyId))
            .filter(this::hasParameters)
            .map(this::getName)
            .toList();
        if (ignoredDependencyNames.isEmpty()) {
            return;
        }
        String automationPackageName = getName(automationPackageId);
        IgnoredDependencyParametersListener listener = context.get(IgnoredDependencyParametersListener.class);
        if (listener != null) {
            listener.onIgnoredDependencyParameters(context, automationPackageName, ignoredDependencyNames);
        } else {
            logger.warn("Execution {}: the parameters of the dependencies {} of the automation package '{}' are ignored: "
                + "the execution did not start from a plan of this automation package.", context.getExecutionId(), ignoredDependencyNames, automationPackageName);
        }
    }

    private boolean hasParameters(String automationPackageId) {
        ParameterManager parameterManager = context.get(ParameterManager.class);
        return parameterManager != null && parameterManager.getParameterAccessor()
            .findByCriteria(AutomationPackageEntity.getAutomationPackageIdCriteria(automationPackageId)) != null;
    }

    private String getName(String automationPackageId) {
        AutomationPackageAccessor accessor = context.get(AutomationPackageAccessor.class);
        AutomationPackage automationPackage = (accessor == null) ? null : accessor.get(automationPackageId);
        return automationPackage == null ? automationPackageId : automationPackage.getAttribute(AbstractOrganizableObject.NAME);
    }
}
