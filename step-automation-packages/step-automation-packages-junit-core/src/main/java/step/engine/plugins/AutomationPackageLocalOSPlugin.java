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
package step.engine.plugins;

import step.automation.packages.*;
import step.automation.packages.deserialization.AutomationPackageSerializationRegistry;
import step.automation.packages.yaml.YamlAutomationPackageVersions;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.core.execution.AbstractExecutionEngineContext;
import step.core.execution.ExecutionContext;
import step.core.execution.ExecutionEngineContext;
import step.core.plugins.Plugin;
import step.functions.accessor.FunctionAccessor;
import step.functions.type.FunctionTypeRegistry;
import step.parameter.ParameterManager;
import step.parameter.automation.AutomationPackageParametersRegistration;
import step.resources.ResourceManager;


/**
 * Registers the automation package manager for local executions in execution engine context
 */
@Plugin(dependencies = {FunctionPlugin.class, ParameterManagerLocalPlugin.class})
public class AutomationPackageLocalOSPlugin extends AbstractExecutionEnginePlugin {

    @Override
    public void initializeExecutionEngineContext(AbstractExecutionEngineContext parentContext, ExecutionEngineContext context) {
        if (context.getOperationMode().isLocal()) {
            FunctionAccessor functionAccessor = context.require(FunctionAccessor.class);
            ResourceManager resourceManager = context.getResourceManager();

            AutomationPackageHookRegistry hookRegistry = context.computeIfAbsent(AutomationPackageHookRegistry.class, automationPackageHookRegistryClass -> new AutomationPackageHookRegistry());
            AutomationPackageSerializationRegistry serRegistry = context.computeIfAbsent(AutomationPackageSerializationRegistry.class, serRegistryClass -> new AutomationPackageSerializationRegistry());

            AutomationPackageParametersRegistration.registerParametersHooks(hookRegistry, serRegistry, context.require(ParameterManager.class));

            AutomationPackageReaderRegistry automationPackageReaderRegistry = context.computeIfAbsent(AutomationPackageReaderRegistry.class, automationPackageReaderClass -> {
                AutomationPackageReaderRegistry automationPackageReaderRegistryInner = new AutomationPackageReaderRegistry(YamlAutomationPackageVersions.ACTUAL_JSON_SCHEMA_PATH, hookRegistry, serRegistry);
                automationPackageReaderRegistryInner.register(new JavaAutomationPackageReader(YamlAutomationPackageVersions.ACTUAL_JSON_SCHEMA_PATH, hookRegistry, serRegistry, context.getConfiguration()));
                return automationPackageReaderRegistryInner;
            });

            AutomationPackageManager automationPackageManager = context.computeIfAbsent(
                AutomationPackageManager.class,
                automationPackageManagerClass -> AutomationPackageManager.createLocalAutomationPackageManager(
                    context.require(FunctionTypeRegistry.class),
                    functionAccessor,
                    context.getPlanAccessor(),
                    resourceManager,
                    automationPackageReaderRegistry,
                    hookRegistry,
                    // Maven dependencies are resolved with the Maven setup of the user, as the Maven command line does
                    AutomationPackageMavenConfig.userMavenSetupProvider()
                )
            );

            // Wire the apResource: resolver for local execution: keyword scripts / datasources embedded
            // in the automation package are resolved on the fly from its archive.
            // The cache root is held by the context rather than by the provider, so that closing the
            // engine deletes it - see LocalApResourceCacheRoot.
            LocalApResourceCacheRoot cacheRoot = context.computeIfAbsent(LocalApResourceCacheRoot.class,
                cacheRootClass -> LocalApResourceCacheRoot.create());

            context.setApResourceProvider(new AutomationPackageResourceProvider(
                cacheRoot.getRoot(),
                automationPackageManager::getAutomationPackageAccessor,
                archiveReference -> context.getFileResolver().resolve(archiveReference),
                file -> automationPackageReaderRegistry.getReaderForFile(file).createAutomationPackageArchive(file, null, null)));
        }
    }


    /**
     * Gives the executions the accessor of the local automation package manager: objects of the engine context are
     * not visible in the execution contexts. The executions read the dependencies of the automation packages from it.
     */
    @Override
    public void initializeExecutionContext(ExecutionEngineContext executionEngineContext, ExecutionContext executionContext) {
        super.initializeExecutionContext(executionEngineContext, executionContext);
        AutomationPackageManager automationPackageManager = executionEngineContext.get(AutomationPackageManager.class);
        if (executionEngineContext.getOperationMode().isLocal() && automationPackageManager != null) {
            executionContext.computeIfAbsent(AutomationPackageAccessor.class, k -> automationPackageManager.getAutomationPackageAccessor());
        }
    }
}
