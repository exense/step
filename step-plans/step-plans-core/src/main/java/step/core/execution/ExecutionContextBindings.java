/*******************************************************************************
 * Copyright (C) 2020, exense GmbH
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


import org.bson.types.ObjectId;
import step.automation.packages.AutomationPackage;
import step.automation.packages.AutomationPackageEntity;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.AbstractContext;
import step.core.accessors.AbstractIdentifiableObject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class ExecutionContextBindings {

    public static final String BINDING_RESOURCE_MANAGER = "resourceManager";
    public static final String BINDING_AP = "automationPackageId";
    /**
     * The ids (hex strings) of the automation package dependencies of the current automation package
     * ({@link #BINDING_AP}), in declaration order
     */
    public static final String BINDING_AP_DEPENDENCIES = "automationPackageDependencyIds";
    public static final String CONFIG_KEY_ALLOW_SENSITIVE_GROOVY_BINDINGS = "tec.expressions.allow.sensitive.groovy.bindings";


    // Static lazy-loaded configuration value
    private static volatile Boolean allowSensitiveGroovyBindings;

    /**
     * Adds an automation package and its dependencies to bindings built outside an execution, e.g. by the plan editor.
     * Plans and keywords are then looked up as in an execution of a plan of this automation package.
     *
     * @param bindings            the bindings, possibly {@code null}. They are not modified
     * @param automationPackageId the id of the automation package, possibly {@code null}. It may come from a client:
     *                            an invalid or unknown id adds nothing
     * @param accessor            the automation package accessor, {@code null} if there is none
     * @return a copy of the bindings with {@link #BINDING_AP} and {@link #BINDING_AP_DEPENDENCIES}. The given bindings
     * if there is no automation package to add
     */
    public static Map<String, Object> withAutomationPackage(Map<String, Object> bindings, String automationPackageId,
                                                            AutomationPackageAccessor accessor) {
        if (automationPackageId == null || accessor == null || !ObjectId.isValid(automationPackageId)) {
            return bindings;
        }
        AutomationPackage automationPackage = accessor.get(automationPackageId);
        if (automationPackage == null) {
            return bindings;
        }
        Map<String, Object> result = (bindings == null) ? new HashMap<>() : new HashMap<>(bindings);
        result.put(BINDING_AP, automationPackageId);
        result.put(BINDING_AP_DEPENDENCIES, List.copyOf(automationPackage.getAutomationPackageDependencyIds()));
        return result;
    }

    /**
     * Returns the bindings to look up the plans and keywords called by an entity, as in an execution. They contain the
     * automation package of the entity ({@link #BINDING_AP}) and its dependencies ({@link #BINDING_AP_DEPENDENCIES}).
     *
     * @param entity   an entity, possibly {@code null}
     * @param accessor the automation package accessor, {@code null} if there is none
     * @return the bindings, or {@code null} if the entity belongs to no automation package
     */
    public static Map<String, Object> ofAutomationPackageEntity(Object entity, AutomationPackageAccessor accessor) {
        if (!(entity instanceof AbstractIdentifiableObject identifiableObject)) {
            return null;
        }
        String automationPackageId = identifiableObject.getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID, String.class);
        return withAutomationPackage(null, automationPackageId, accessor);
    }

    /**
     * Adds default automation package dependencies to bindings that name no automation package.
     *
     * @param bindings            the bindings, possibly {@code null}. They are not modified
     * @param defaultDependencies the provider of the default dependencies, {@code null} if there is none
     * @return a copy of the bindings with {@link #BINDING_AP_DEPENDENCIES} or the given bindings if they name an
     * automation package or if there is no provider
     */
    public static Map<String, Object> withDefaultDependencies(Map<String, Object> bindings,
                                                              DefaultAutomationPackageDependenciesProvider defaultDependencies) {
        if (defaultDependencies == null || (bindings != null && bindings.get(BINDING_AP) != null)) {
            return bindings;
        }
        Map<String, Object> result = (bindings == null) ? new HashMap<>() : new HashMap<>(bindings);
        result.put(BINDING_AP_DEPENDENCIES, List.copyOf(defaultDependencies.getDependencyIds()));
        return result;
    }

    /**
     * Returns the bindings of a lookup made outside an execution, e.g. by the plan editor. Plans and keywords are then
     * looked up as in an execution of a plan of this automation package (see {@link #withAutomationPackage}). Without
     * automation package, the default dependencies of the context apply (see {@link #withDefaultDependencies}).
     *
     * @param bindings            the bindings, possibly {@code null}. They are not modified
     * @param automationPackageId the id of the automation package, possibly {@code null}
     * @param context             gives the {@link AutomationPackageAccessor} and the
     *                            {@link DefaultAutomationPackageDependenciesProvider}, both optional
     */
    public static Map<String, Object> forLookup(Map<String, Object> bindings, String automationPackageId, AbstractContext context) {
        Objects.requireNonNull(context, "context must not be null");
        Map<String, Object> result = withAutomationPackage(bindings, automationPackageId, context.get(AutomationPackageAccessor.class));
        return withDefaultDependencies(result, context.get(DefaultAutomationPackageDependenciesProvider.class));
    }

    /**
     * Returns the bindings to look up the plans and keywords called by an entity, as {@link #forLookup} does with the
     * automation package of the entity.
     *
     * @param entity  an entity, possibly {@code null}
     * @param context gives the {@link AutomationPackageAccessor} and the
     *                {@link DefaultAutomationPackageDependenciesProvider}, both optional
     * @return the bindings, {@code null} if there are none
     */
    public static Map<String, Object> forCallsOf(Object entity, AbstractContext context) {
        Objects.requireNonNull(context, "context must not be null");
        Map<String, Object> result = ofAutomationPackageEntity(entity, context.get(AutomationPackageAccessor.class));
        return withDefaultDependencies(result, context.get(DefaultAutomationPackageDependenciesProvider.class));
    }

    public static Map<String, Object> get(ExecutionContext context) {
        // Thread-safe lazy initialization of static configuration value
        if (allowSensitiveGroovyBindings == null) {
            synchronized (ExecutionContextBindings.class) {
                if (allowSensitiveGroovyBindings == null) {
                    allowSensitiveGroovyBindings = context.getConfiguration()
                        .getPropertyAsBoolean(CONFIG_KEY_ALLOW_SENSITIVE_GROOVY_BINDINGS, false);
                }
            }
        }
        Map<String, Object> bindings = new HashMap<String, Object>();
        if (allowSensitiveGroovyBindings) {
            bindings.put("context", context);
            bindings.put("variables", context.getVariablesManager());
            bindings.put(BINDING_RESOURCE_MANAGER, context.getResourceManager());
        }
        //Add all variables as binding
        bindings.putAll(context.getVariablesManager().getAllVariables());
        //Add plan, useful for activation expression and not sensitive
        bindings.put("plan", context.getPlan());
        // The current automation package and its dependencies select the keywords and plans: entities of the current
        // package first, then entities of its dependencies. Other dependency entities are never selected
        String currentAutomationPackageId = AutomationPackageExecutionScope.getCurrentAutomationPackageId(context);
        if (currentAutomationPackageId != null) {
            bindings.put(BINDING_AP, currentAutomationPackageId);
            bindings.put(BINDING_AP_DEPENDENCIES, AutomationPackageExecutionScope.of(context).getDependencyIds(currentAutomationPackageId));
        }
        return bindings;
    }

}

