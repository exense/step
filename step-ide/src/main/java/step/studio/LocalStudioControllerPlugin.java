package step.studio;

import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.automation.packages.ApResourceProvider;
import step.automation.packages.AutomationPackageManager;
import step.automation.packages.AutomationPackagePlugin;
import step.automation.packages.AutomationPackageReaderRegistry;
import step.automation.packages.LocalApResourceProvider;
import step.automation.packages.LocalAutomationPackageDirectoryProvider;
import step.core.GlobalContext;
import step.core.controller.ControllerSettingAccessor;
import step.core.execution.DefaultAutomationPackageDependenciesProvider;
import step.core.execution.ExecutionDiversion;
import step.core.plugins.AbstractControllerPlugin;
import step.core.plugins.Plugin;
import step.core.scheduler.ExecutionScheduler;
import step.functions.accessor.FunctionAccessor;
import step.functions.type.FunctionTypeRegistry;
import step.resources.ResourceManagerImpl;
import step.studio.api.LocalFileSystemServices;
import step.studio.api.LocalStudioServices;

@Plugin(dependencies = AutomationPackagePlugin.class)
public class LocalStudioControllerPlugin extends AbstractControllerPlugin {
    private static final Logger logger = LoggerFactory.getLogger(LocalStudioControllerPlugin.class);

    @Override
    public void serverStart(GlobalContext context) throws Exception {
        logger.debug("LocalStudioControllerPlugin serverStart");
        var model = LocalStudioModel.get();

        model.setResourceManager((ResourceManagerImpl) context.getResourceManager());
        model.setFileResolver(context.getFileResolver());
        model.setAutomationPackageReaderRegistry(context.require(AutomationPackageReaderRegistry.class));
        context.put(ExecutionDiversion.class, model);
        // Lets the automation package services browse the package open in the editor under the 'local'
        // id, so that the IDE and a Step server expose the very same ap-resource services.
        context.put(LocalAutomationPackageDirectoryProvider.class, model::getCurrentAutomationPackageDirectory);

        var services = context.getServiceRegistrationCallback();
        services.registerService(LocalStudioServices.class);
        services.registerService(LocalFileSystemServices.class);

        // The studio dependency manager uses its own isolated AP manager to deploy dependencies
        StudioAutomationPackageDependencyManager dependencyManager = new StudioAutomationPackageDependencyManager(
            () -> context.require(AutomationPackageManager.class).createIsolated(new ObjectId(), new ObjectId().toHexString(),
                context.require(FunctionTypeRegistry.class), context.require(FunctionAccessor.class)));
        model.setDependencyManager(dependencyManager);
        // Custom AP dependencies provider used for lookups of call plans and call keywords
        context.put(DefaultAutomationPackageDependenciesProvider.class, dependencyManager::getDependencyIds);

        // The resources of the open package are resolved in its directory. The dependencies are deployed in a manager
        // of their own, not in the main manager of the controller: the provider of the controller cannot resolve their
        // resources, the dependency manager does. Any other package is resolved by the provider of the controller.
        ApResourceProvider controllerProvider = context.getApResourceProvider();
        ApResourceProvider withDependencies = (automationPackageId, relativePath) -> {
            if (dependencyManager.isDependency(automationPackageId)) {
                return dependencyManager.resolveResource(automationPackageId, relativePath);
            } else if (controllerProvider == null) {
                throw new RuntimeException("No provider is configured to resolve the resource " + relativePath
                    + " of the automation package " + automationPackageId);
            } else {
                return controllerProvider.resolve(automationPackageId, relativePath);
            }
        };
        context.setApResourceProvider(new LocalApResourceProvider(
            () -> LocalStudioModel.get().getCurrentAutomationPackageDirectory(), withDependencies));
    }

    @Override
    public void initializeData(GlobalContext context) throws Exception {
        // The scheduling is switched off by LocalStudio: the setting is aligned so that the scheduler is reported as disabled
        context.require(ControllerSettingAccessor.class).updateOrCreateSetting(ExecutionScheduler.SETTING_SCHEDULER_ENABLED, Boolean.FALSE.toString());
    }

    @Override
    public void finalizeStart(GlobalContext context) throws Exception {
        logger.debug("LocalStudioControllerPlugin finalizeStart");
        LocalStudioModel.get().onStartupFinished();
    }

    @Override
    public void postShutdownHook() {
        LocalStudioModel.get().onShutdown();
    }
}
