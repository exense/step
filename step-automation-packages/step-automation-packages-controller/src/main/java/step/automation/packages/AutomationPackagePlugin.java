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
package step.automation.packages;

import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.automation.packages.accessor.AutomationPackageAccessor;
import step.automation.packages.accessor.AutomationPackageAccessorImpl;
import step.automation.packages.deserialization.AutomationPackageSerializationRegistry;
import step.automation.packages.execution.AutomationPackageExecutor;
import step.automation.packages.scheduler.AutomationPackageSchedulerPlugin;
import step.automation.packages.yaml.YamlAutomationPackageVersions;
import step.core.GlobalContext;
import step.core.accessors.AbstractIdentifiableObject;
import step.core.collections.Collection;
import step.core.controller.ControllerSetting;
import step.core.controller.ControllerSettingAccessor;
import step.core.controller.ControllerSettingPlugin;
import step.core.deployment.ObjectHookControllerPlugin;
import step.core.execution.model.ExecutionNoticeSeverity;
import step.core.execution.notices.ExecutionNoticeManager;
import step.core.execution.notices.ExecutionNoticeType;
import step.core.imports.ImportContext;
import step.core.objectenricher.ObjectHookRegistry;
import step.core.plugins.AbstractControllerPlugin;
import step.core.plugins.Plugin;
import step.engine.plugins.ExecutionEnginePlugin;
import step.framework.server.tables.Table;
import step.framework.server.tables.TableRegistry;
import step.functions.accessor.FunctionAccessor;
import step.functions.manager.FunctionManager;
import step.functions.type.FunctionTypeRegistry;
import step.functions.plugin.FunctionControllerPlugin;
import step.repositories.ArtifactRepositoryConstants;
import step.resources.ResourceManagerControllerPlugin;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.function.BiConsumer;

import static step.automation.packages.AutomationPackageLocks.AUTOMATION_PACKAGE_READ_LOCK_TIMEOUT_SECS;
import static step.automation.packages.AutomationPackageLocks.AUTOMATION_PACKAGE_READ_LOCK_TIMEOUT_SECS_DEFAULT;
import static step.automation.packages.execution.RepositoryWithAutomationPackageSupport.CONFIGURATION_MAVEN_FOLDER;
import static step.automation.packages.execution.RepositoryWithAutomationPackageSupport.DEFAULT_MAVEN_FOLDER;
import static step.repositories.ArtifactRepositoryConstants.MAVEN_EMPTY_SETTINGS;

@Plugin(dependencies = {ObjectHookControllerPlugin.class, ResourceManagerControllerPlugin.class, FunctionControllerPlugin.class, AutomationPackageSchedulerPlugin.class, ControllerSettingPlugin.class})
public class AutomationPackagePlugin extends AbstractControllerPlugin {

    private static final Logger log = LoggerFactory.getLogger(AutomationPackagePlugin.class);
    public static final String CONFIGURATION_MAVEN_MAX_AGE = "repository.artifact.maven.max.age.minutes";
    public static final String CONFIGURATION_MAVEN_CLEANUP_FREQUENCY = "repository.artifact.maven.cleanup.frequency.minutes";
    public static final Long DEFAULT_MAVEN_MAX_AGE = 1440L;
    public static final Long DEFAULT_MAVEN_CLEANUP_FREQUENCY = 60L;
    private static final Integer DEFAULT_MAX_VERSIONS_PER_AP = 0; //quota disabled
    private static final String CONFIGURATION_MAX_VERSIONS_PER_AP = "automation.packages.max.versions.per.package";
    // Sub-folders of the resource directory holding the temporary resources of isolated executions and AP staging
    private static final String ISOLATED_RESOURCES_FOLDER = "temp_isolated_ap";
    private static final String STAGING_RESOURCES_FOLDER = "temp_staging_ap";
    protected AutomationPackageLocks automationPackageLocks;
    private AutomationPackageAccessor packageAccessor;
    private File isolatedResourcesRoot;
    private File stagingResourcesRoot;
    private AutomationPackageReaderRegistry automationPackageReaderRegistry;
    private File apResourceCacheRoot;
    private ExecutionNoticeManager executionNoticeManager;

    @Override
    public void serverStart(GlobalContext context) throws Exception {
        super.serverStart(context);

        //Might be used by EE plugin creating AP manager EE
        Integer readLockTimeout = context.getConfiguration().getPropertyAsInteger(AUTOMATION_PACKAGE_READ_LOCK_TIMEOUT_SECS,
            AUTOMATION_PACKAGE_READ_LOCK_TIMEOUT_SECS_DEFAULT);
        automationPackageLocks = new AutomationPackageLocks(readLockTimeout);
        context.put(AutomationPackageLocks.class, automationPackageLocks);

        executionNoticeManager = context.get(ExecutionNoticeManager.class);
        if (executionNoticeManager != null) {
            executionNoticeManager.register(new ExecutionNoticeType(
                AutomationPackageExecutionPlugin.IGNORED_DEPENDENCY_PARAMETERS_NOTICE_TYPE_ID,
                "Automation packages",
                ExecutionNoticeSeverity.WARNING,
                "The parameters of the dependencies {dependencies} of the automation package <b>{automationPackage}</b> are ignored: " +
                    "this execution did not start from a plan of this automation package. Its keywords may fail without these parameters."));
        }

        Collection<AutomationPackage> collection = context.getCollectionFactory().getCollection(AutomationPackageEntity.entityName, AutomationPackage.class);

        packageAccessor = new AutomationPackageAccessorImpl(collection);
        context.put(AutomationPackageAccessor.class, packageAccessor);
        context.getEntityManager().register(new AutomationPackageEntity(packageAccessor));
        context.getEntityManager().registerImportHook(new AutomationPackageImportHook());

        // for table services we use the extended AutomationPackage object containing more information about linked resources
        Collection<AutomationPackageTableRecord> extendedCollection = context.getCollectionFactory().getCollection(AutomationPackageEntity.entityName, AutomationPackageTableRecord.class);
        Table<AutomationPackageTableRecord> table = new Table<>(extendedCollection, "automation-package-read", true)
            .withTableFiltersFactory(tableParameters -> AutomationPackageTableParameters.getTableFilter(tableParameters, packageAccessor))
            .withResultItemTransformer(new AutomationPackageTableTransformer(context.getResourceManager(), packageAccessor));
        context.get(TableRegistry.class).register(AutomationPackageEntity.entityName, table);

        context.getServiceRegistrationCallback().registerService(AutomationPackageServices.class);

        AutomationPackageHookRegistry hookRegistry = new AutomationPackageHookRegistry();
        context.put(AutomationPackageHookRegistry.class, hookRegistry);

        AutomationPackageSerializationRegistry serRegistry = new AutomationPackageSerializationRegistry();
        context.put(AutomationPackageSerializationRegistry.class, serRegistry);

        automationPackageReaderRegistry = new AutomationPackageReaderRegistry(YamlAutomationPackageVersions.ACTUAL_JSON_SCHEMA_PATH, hookRegistry, serRegistry);
        JavaAutomationPackageReader javaAutomationPackageReader = new JavaAutomationPackageReader(YamlAutomationPackageVersions.ACTUAL_JSON_SCHEMA_PATH, hookRegistry, serRegistry, context.getConfiguration());
        automationPackageReaderRegistry.register(javaAutomationPackageReader);
        context.put(AutomationPackageReaderRegistry.class, automationPackageReaderRegistry);

        apResourceCacheRoot = new File(context.getConfiguration().getProperty(
            ApResourceCache.CACHE_DIR_PROPERTY, ApResourceCache.DEFAULT_CACHE_DIR));

        // Install the apResource resolver on the global FileResolver used by the function types.
        // Non-isolated (deployed) executions resolve keyword scripts / datasources through this global
        // resolver (see AbstractFunctionType.registerFile), so it must know how to resolve
        // apResource:<apId>:<path> references against the globally deployed automation packages.
        // Isolated executions resolve through their own execution-context FileResolver, which is wired
        // separately in AutomationPackageExecutionPlugin using the pushed isolated accessor.
        context.setApResourceProvider(new AutomationPackageResourceProvider(
            apResourceCacheRoot,
            () -> packageAccessor,
            archiveReference -> context.getFileResolver().resolve(archiveReference),
            file -> automationPackageReaderRegistry.getReaderForFile(file).createAutomationPackageArchive(file, null, null)));
    }

    public static class AutomationPackageImportHook implements BiConsumer<Object, ImportContext> {

        @Override
        public void accept(Object o, ImportContext importContext) {
            if (o instanceof AbstractIdentifiableObject entity) {
                AutomationPackageEntity.removeAutomationPackageLink(entity);
            }
        }
    }

    @Override
    public void afterInitializeData(GlobalContext context) throws Exception {
        super.afterInitializeData(context);

        if (context.get(AutomationPackageManager.class) == null) {
            log.info("Creating the automation package manager");

            boolean localFeaturesEnabled = AutomationPackageConfiguration.isLocalFeaturesEnabled(context.getConfiguration());
            AutomationPackageMavenConfig.ConfigProvider mavenConfigProvider;
            if (localFeaturesEnabled) {
                mavenConfigProvider = AutomationPackageMavenConfig.userMavenSetupProvider();
            } else {
                mavenConfigProvider = new MavenConfigProviderImpl(
                    context.require(ControllerSettingAccessor.class),
                    context.getConfiguration().getPropertyAsFile(CONFIGURATION_MAVEN_FOLDER, new File(DEFAULT_MAVEN_FOLDER)),
                    Duration.ofMinutes(context.getConfiguration().getPropertyAsLong(CONFIGURATION_MAVEN_MAX_AGE, DEFAULT_MAVEN_MAX_AGE)),
                    Duration.ofMinutes(context.getConfiguration().getPropertyAsLong(CONFIGURATION_MAVEN_CLEANUP_FREQUENCY, DEFAULT_MAVEN_CLEANUP_FREQUENCY))
                );
            }

            //Get parallel max version
            Integer maxVersionPerPackage = context.getConfiguration().getPropertyAsInteger(CONFIGURATION_MAX_VERSIONS_PER_AP, DEFAULT_MAX_VERSIONS_PER_AP);

            // moved to 'afterInitializeData' to have the schedule accessor in context
            // here we pass the step.automation.packages.AutomationPackageMavenConfig.ConfigProvider to resolve maven settings dynamically
            // when we upload (deploy) the automation package from artifactory (the maven configuration can be changed either
            // via Step Parameters or via Controller settings)
            AutomationPackageManager packageManager;
            if (localFeaturesEnabled) {
                // Step Studio: the plans, keywords and parameters of the controller are the ones of the edited
                // automation package, saved to its files. The manager keeps the ones it deploys apart from them
                packageManager = AutomationPackageManager.createStudioAutomationPackageManager(
                    context.require(AutomationPackageAccessor.class),
                    context.require(FunctionTypeRegistry.class),
                    context.getResourceManager(),
                    context.require(AutomationPackageHookRegistry.class),
                    context.require(AutomationPackageReaderRegistry.class),
                    automationPackageLocks,
                    mavenConfigProvider,
                    maxVersionPerPackage,
                    context.get(ObjectHookRegistry.class)
                );
            } else {
                packageManager = AutomationPackageManager.createMainAutomationPackageManager(
                    context.require(AutomationPackageAccessor.class),
                    context.require(FunctionManager.class),
                    context.require(FunctionAccessor.class),
                    context.getPlanAccessor(),
                    context.getResourceManager(),
                    context.require(AutomationPackageHookRegistry.class),
                    context.require(AutomationPackageReaderRegistry.class),
                    automationPackageLocks,
                    mavenConfigProvider,
                    maxVersionPerPackage,
                    context.get(ObjectHookRegistry.class)
                );
            }

            File resourcesDir = new File(ResourceManagerControllerPlugin.getResourceDir(context.getConfiguration()));
            isolatedResourcesRoot = new File(resourcesDir, ISOLATED_RESOURCES_FOLDER);
            stagingResourcesRoot = new File(resourcesDir, STAGING_RESOURCES_FOLDER);
            // no execution or deployment is running at startup, remaining files are leftovers of a previous controller
            // run that couldn't clean them up (i.e. crash)
            deleteLeftovers(isolatedResourcesRoot);
            deleteLeftovers(stagingResourcesRoot);
            packageManager.setIsolatedResourcesRoot(isolatedResourcesRoot);
            packageManager.setStagingResourcesRoot(stagingResourcesRoot);
            packageManager.setLocalFileDependenciesAllowed(localFeaturesEnabled);

            // Only the MAIN manager owns the apResource cache lifecycle (wipe on redeploy/delete).
            packageManager.setApResourceCacheRoot(apResourceCacheRoot);
            context.put(AutomationPackageManager.class, packageManager);
        }
    }

    private static void deleteLeftovers(File folder) {
        String[] leftovers = folder.list();
        if (leftovers != null && leftovers.length > 0) {
            log.warn("Deleting {} leftover temporary folder(s) of a previous controller run in {}", leftovers.length, folder.getAbsolutePath());
            deleteTemporaryFolder(folder);
        }
    }

    private static void deleteTemporaryFolder(File folder) {
        try {
            FileUtils.deleteDirectory(folder);
        } catch (IOException e) {
            log.warn("Unable to delete the temporary folder {}", folder.getAbsolutePath(), e);
        }
    }

    @Override
    public void serverStop(GlobalContext context) {
        super.serverStop(context);
        try {
            AutomationPackageManager automationPackageManager = context.get(AutomationPackageManager.class);
            if (automationPackageManager != null) {
                automationPackageManager.cleanup();
            }
        } catch (Exception e) {
            log.warn("Unable to finalize automaton package manager");
        }

        try {
            AutomationPackageExecutor executor = context.get(AutomationPackageExecutor.class);
            if (executor != null) {
                executor.shutdown();
            }
        } catch (InterruptedException e) {
            log.warn("Interrupted", e);
        }

        // the executions are terminated before the plugins are stopped and the isolated contexts have been closed by
        // the executor shutdown above: remaining folders couldn't be cleaned up (i.e. pending asynchronous deployments)
        if (isolatedResourcesRoot != null) {
            deleteTemporaryFolder(isolatedResourcesRoot);
        }
        if (stagingResourcesRoot != null) {
            deleteTemporaryFolder(stagingResourcesRoot);
        }
    }

    @Override
    public ExecutionEnginePlugin getExecutionEnginePlugin() {
        return new AutomationPackageExecutionPlugin(automationPackageLocks, packageAccessor,
            apResourceCacheRoot, automationPackageReaderRegistry, executionNoticeManager);
    }

    private static class MavenConfigProviderImpl implements AutomationPackageMavenConfig.ConfigProvider {

        private final ControllerSettingAccessor controllerSettingAccessor;
        private final File localFileRepository;
        private final Duration maxAge;
        private final Duration cleanupFrequency;

        public MavenConfigProviderImpl(ControllerSettingAccessor controllerSettingAccessor, File localFileRepository, Duration maxAge, Duration cleanupFrequency) {
            this.controllerSettingAccessor = controllerSettingAccessor;
            this.localFileRepository = localFileRepository;
            this.maxAge = maxAge;
            this.cleanupFrequency = cleanupFrequency;
        }

        @Override
        public AutomationPackageMavenConfig getConfig() {
            // default maven configuration in controller settings
            String mavenSettings;
            String settingsXml;

            mavenSettings = ArtifactRepositoryConstants.MAVEN_SETTINGS_PREFIX + ArtifactRepositoryConstants.ARTIFACT_PARAM_MAVEN_SETTINGS_DEFAULT;
            ControllerSetting controllerSetting = controllerSettingAccessor.getSettingByKey(mavenSettings);
            if (controllerSetting == null || controllerSetting.getValue() == null) {
                log.warn("No settings found for \"" + mavenSettings + "\", using empty settings instead.");
                controllerSettingAccessor.updateOrCreateSetting(mavenSettings, MAVEN_EMPTY_SETTINGS);
                controllerSetting = controllerSettingAccessor.getSettingByKey(mavenSettings);
                settingsXml = controllerSetting == null ? null : controllerSetting.getValue();
            } else {
                settingsXml = controllerSetting.getValue();
            }

            return new AutomationPackageMavenConfig(settingsXml, localFileRepository, maxAge, cleanupFrequency);
        }
    }
}
