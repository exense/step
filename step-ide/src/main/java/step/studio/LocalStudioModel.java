package step.studio;

import ch.exense.commons.app.Configuration;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.function.Failable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.agents.provisioning.local.LocalAgentProvisioningConfiguration;
import step.attachments.FileResolver;
import step.automation.packages.AutomationPackageReaderRegistry;
import step.automation.packages.AutomationPackageUpdateResult;
import step.automation.packages.JavaAutomationPackageArchive;
import step.automation.packages.JavaAutomationPackageReader;
import step.automation.packages.yaml.AutomationPackageDescriptorReader;
import step.automation.packages.yaml.AutomationPackageYamlFragmentManager;
import step.core.collections.AutomationPackageCollectionFactory;
import step.core.execution.ExecutionDiversion;
import step.core.execution.model.ExecutionParameters;
import step.framework.server.ControllerServer;
import step.parameter.Parameter;
import step.plans.parser.yaml.YamlPlan;
import step.resources.ResourceManagerImpl;
import step.studio.api.LocalExecutionDelegate;
import step.studio.api.LocalExecutionRequest;
import step.studio.api.RemoteDefaults;
import step.studio.api.RemoteDeploymentRequest;
import step.studio.api.RemoteExecution;
import step.studio.api.RemoteExecutionRequest;
import step.studio.api.StepConnectionInfo;
import step.studio.api.StudioDelegator;
import step.studio.collections.CurrentlyOpenedAutomationPackageCollectionFactory;
import step.studio.exceptions.FileExistsException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static step.core.Constants.STEP_YAML_SCHEMA_VERSION_STRING;

/*
 * This is a singleton class that represents IDE-specific state and logic.
 * For instance, it contains information about which automation package the user
 * is currently working with. It also acts as a bridge between the controller (services)
 * and the CLI, passing information or functionality calls in both directions.
 */
public class LocalStudioModel implements ExecutionDiversion {
    private static final Logger logger = LoggerFactory.getLogger(LocalStudioModel.class);
    private static final LocalStudioModel instance = new LocalStudioModel();

    private AutomationPackageReaderRegistry automationPackageReaderRegistry;

    private final List<Path> directoriesToCleanupOnShutdown = new CopyOnWriteArrayList<>();
    public final StartupHooks startupHooks = new StartupHooks();
    private ResourceManagerImpl resourceManager;
    private StudioDelegator delegator;
    private Path currentAutomationPackageDirectory;
    private AutomationPackageYamlFragmentManager currentFragmentManager;
    private volatile List<String> currentAutomationPackageWarnings = List.of();
    private volatile StudioAutomationPackageDependencyManager dependencyManager;
    private FileResolver fileResolver;
    private CompletableFuture<Void> startupAwaitFuture;
    private CompletableFuture<Void> shutdownAwaitFuture;
    private String studioResourcePath = "dist/step-ide"; // must neither start, nor end, with a slash; Overridden in the EE variant.
    private int port = ControllerServer.DEFAULT_PORT; // the port of the Studio backend, set from its configuration by LocalStudio
    private StudioUserState userState;


    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    /**
     * @return the connection to the controller of the Studio backend
     */
    public StepConnectionInfo getLocalConnection() {
        return StepConnectionInfo.local(port);
    }

    /**
     * @return the state kept for the user between runs, {@code null} before the Studio backend is created
     */
    public StudioUserState getUserState() {
        return userState;
    }

    public void setUserState(StudioUserState userState) {
        this.userState = Objects.requireNonNull(userState, "userState must not be null");
    }

    public String getStudioResourcePath() {
        return studioResourcePath;
    }

    public void setStudioResourcePath(String studioResourcePath) {
        this.studioResourcePath = Objects.requireNonNull(studioResourcePath, "studioResourcePath must not be null");
    }

    /**
     * @return whether the UI is bundled and served by the Studio backend. Otherwise, the Studio runs in development
     * mode and the frontend development server serves the UI.
     */
    public boolean isStudioUiBundled() {
        return LocalStudioModel.class.getResource("/" + studioResourcePath + "/index.html") != null;
    }

    public static LocalStudioModel get() {
        return instance;
    }

    private LocalStudioModel() {
    }

    /**
     * Sets the registry of the automation package readers of the IDE backend, which carries the JSON schema, hooks and
     * serializers registered by the controller plugins (the EE ones included in the EE edition).
     */
    public void setAutomationPackageReaderRegistry(AutomationPackageReaderRegistry automationPackageReaderRegistry) {
        this.automationPackageReaderRegistry = Objects.requireNonNull(automationPackageReaderRegistry, "automationPackageReaderRegistry must not be null");
    }

    public void setResourceManager(ResourceManagerImpl resourceManager) {
        this.resourceManager = resourceManager;
        logger.debug("Setting resource manager to {}", resourceManager);
    }

    public void useExistingAutomationPackageDirectory(Path apDir, boolean upgrade) throws Exception {
        validateExistingAutomationPackageDirectory(apDir);
        useAutomationPackageDirectory(apDir, upgrade);
    }

    public void useNewAutomationPackageDirectory(Path apDir, String apName) throws Exception {
        initializeAPDirectory(apDir, apName);
        useAutomationPackageDirectory(apDir, false);
    }

    private void useAutomationPackageDirectory(Path apDir, boolean upgrade) throws Exception {
        AutomationPackageReaderRegistry readerRegistry = Objects.requireNonNull(automationPackageReaderRegistry,
            "No automation package reader registry set, the Studio backend is not started");
        JavaAutomationPackageReader reader = (JavaAutomationPackageReader) readerRegistry.<JavaAutomationPackageArchive>getReaderByType(JavaAutomationPackageArchive.TYPE);
        var fragmentManager = reader.getAutomationPackageYamlFragmentManager(apDir.toFile(), this.resourceManager, upgrade);
        Properties properties = new Properties();

        // TODO: decide on the final implementation (or make it user-selectable), then remove dead code
        int variant = 1;
        if (variant == 1) {
            properties.setProperty(String.format(AutomationPackageYamlFragmentManager.PROPERTY_NEW_OBJECT_FRAGMENT_MODE, Parameter.ENTITY_NAME), AutomationPackageYamlFragmentManager.NewObjectFragmentMode.FRAGMENT.name());
            properties.setProperty(String.format(AutomationPackageYamlFragmentManager.PROPERTY_NEW_OBJECT_FRAGMENT_PATH, Parameter.ENTITY_NAME), "parameters.yml");
        }
        if (variant == 2) {
            String mainFile = fragmentManager.descriptorYaml.getFragmentPath().toFile().getName();
            properties.setProperty(String.format(AutomationPackageYamlFragmentManager.PROPERTY_NEW_OBJECT_FRAGMENT_MODE, Parameter.ENTITY_NAME), AutomationPackageYamlFragmentManager.NewObjectFragmentMode.FRAGMENT.name());
            properties.setProperty(String.format(AutomationPackageYamlFragmentManager.PROPERTY_NEW_OBJECT_FRAGMENT_PATH, Parameter.ENTITY_NAME), mainFile);
            properties.setProperty(String.format(AutomationPackageYamlFragmentManager.PROPERTY_NEW_OBJECT_FRAGMENT_MODE, YamlPlan.PLANS_ENTITY_NAME), AutomationPackageYamlFragmentManager.NewObjectFragmentMode.FRAGMENT.name());
            properties.setProperty(String.format(AutomationPackageYamlFragmentManager.PROPERTY_NEW_OBJECT_FRAGMENT_PATH, YamlPlan.PLANS_ENTITY_NAME), mainFile);
            properties.setProperty(String.format(AutomationPackageYamlFragmentManager.PROPERTY_NEW_OBJECT_FRAGMENT_MODE, "keywords"), AutomationPackageYamlFragmentManager.NewObjectFragmentMode.FRAGMENT.name());
            properties.setProperty(String.format(AutomationPackageYamlFragmentManager.PROPERTY_NEW_OBJECT_FRAGMENT_PATH, "keywords"), mainFile);
        }
        fragmentManager.setProperties(properties);
        var automationPackageCollectionFactory = new AutomationPackageCollectionFactory(new Properties(), fragmentManager);
        List<String> dependencyWarnings = (dependencyManager == null) ? List.of()
            : dependencyManager.deployDependencies(fragmentManager, automationPackageCollectionFactory);
        CurrentlyOpenedAutomationPackageCollectionFactory.getInstance().setCurrentFactory(automationPackageCollectionFactory);
        this.currentAutomationPackageDirectory = apDir.toAbsolutePath().normalize();
        this.currentFragmentManager = fragmentManager;
        this.fileResolver.setUnprefixedRoot(apDir);
        List<String> warnings = new ArrayList<>(AutomationPackageProjectInspector.inspect(apDir));
        warnings.addAll(dependencyWarnings);
        this.currentAutomationPackageWarnings = List.copyOf(warnings);
        currentAutomationPackageWarnings.forEach(logger::warn);
        if (userState != null) {
            userState.addRecentAutomationPackage(currentAutomationPackageDirectory, getCurrentAutomationPackageName());
        }
    }

    private Path findAutomationPackageDescriptorPath(Path apDirectory) {
        for (String fileName : JavaAutomationPackageArchive.METADATA_FILES) {
            Path metadataFile = apDirectory.resolve(fileName);
            if (Files.isRegularFile(metadataFile)) {
                return metadataFile;
            }
        }
        return null;
    }

    private Path resolveAndCheckBaseDirectory(Path apDirectory, boolean forInitialization) {
        if (apDirectory == null) {
            throw new IllegalArgumentException("Directory path must not be null");
        }
        Path resolvedDir = apDirectory.toAbsolutePath().normalize();

        if (!Files.exists(resolvedDir)) {
            if (forInitialization) {
                return resolvedDir;
            }
            throw new IllegalArgumentException("Path does not exist: " + resolvedDir);
        }

        if (!Files.isDirectory(resolvedDir)) {
            throw new IllegalArgumentException("Path exists but is not a directory: " + resolvedDir);
        }

        if (!Files.isReadable(resolvedDir)) {
            throw new IllegalArgumentException("Directory is not readable: " + resolvedDir);
        }

        // This is an absolute edge case, but in theory we could get away with read-only directories in some cases (not very useful for an editor though).
        if (forInitialization && !Files.isWritable(resolvedDir)) {
            throw new IllegalArgumentException("Directory is not writable: " + resolvedDir);
        }

        return resolvedDir;
    }

    public void validateExistingAutomationPackageDirectory(Path apDirectory) {
        Path resolvedDir = resolveAndCheckBaseDirectory(apDirectory, false);
        if (findAutomationPackageDescriptorPath(resolvedDir) == null) {
            String message = "Directory " + resolvedDir + " does not contain an automation package descriptor.";
            Path resourcesDirectory = AutomationPackageProjectInspector.findResourcesDirectoryWithDescriptor(resolvedDir).orElse(null);
            if (resourcesDirectory != null) {
                message += " One was found in " + resourcesDirectory + ": open that directory instead.";
            }
            throw new IllegalArgumentException(message);
        }
    }

    public void validateInitializableAutomationPackageDirectory(Path apDirectory, boolean allowExistingDescriptor) throws FileExistsException {
        Path resolvedDir = resolveAndCheckBaseDirectory(apDirectory, true);
        if (!allowExistingDescriptor) {
            Path existingDescriptor = findAutomationPackageDescriptorPath(resolvedDir);
            if (existingDescriptor != null) {
                throw new FileExistsException(existingDescriptor);
            }
        }
    }

    private void initializeAPDirectory(Path apDir, String apName) throws Exception {
        Objects.requireNonNull(apDir, "apDir must not be null");

        // 1. Create the directory if it doesn't exist (we allow this from the CLI)
        if (!Files.exists(apDir)) {
            Files.createDirectories(apDir);
            logger.info("Created new Automation Package directory: {}", apDir.toAbsolutePath());
        }

        if (!Files.isDirectory(apDir)) {
            String error = String.format("Path %s is not a usable directory, unable to initialize Automation Package", apDir.toAbsolutePath());
            logger.error(error);
            throw new IllegalArgumentException(error);
        }

        Path descriptor = Objects.requireNonNullElseGet(findAutomationPackageDescriptorPath(apDir),
            () -> apDir.resolve(JavaAutomationPackageArchive.METADATA_FILES.getFirst())
        );

        logger.info("Initializing AP descriptor: {}", descriptor.toAbsolutePath());

        if (apName == null || apName.isBlank()) {
            Path fileName = apDir.getFileName();
            // Edge case: FS roots (/ or C:) apparently return a null filename
            apName = fileName != null ? fileName.toString() : "root-directory";
        }

        String yamlName = apName.replace("\\", "\\\\").replace("\"", "\\\"");
        String content = "version: \"" + STEP_YAML_SCHEMA_VERSION_STRING + "\"\nname: \"" + yamlName + "\"\n";
        Files.writeString(descriptor, content);
    }

    public Path getCurrentAutomationPackageDirectory() {
        return currentAutomationPackageDirectory;
    }

    public String getCurrentAutomationPackageName() {
        if (currentAutomationPackageDirectory == null) {
            return null;
        }
        try {
            Path apDescriptor = Objects.requireNonNull(findAutomationPackageDescriptorPath(currentAutomationPackageDirectory),
                "Unexpected: unable to find automation package descriptor in " + currentAutomationPackageDirectory);
            return Objects.requireNonNullElse(AutomationPackageDescriptorReader.getAutomationPackageName(apDescriptor), "WARNING: AP name not set");
        } catch (Exception e) {
            logger.error("Unexpected: failed to read automation package name from current automation package directory", e);
            return "ERROR while reading AP name, see log";
        }
    }

    public void closeCurrentAutomationPackage() {
        CurrentlyOpenedAutomationPackageCollectionFactory.getInstance().setCurrentFactory(null);
        this.currentAutomationPackageDirectory = null;
        this.currentFragmentManager = null;
        this.currentAutomationPackageWarnings = List.of();
        if (dependencyManager != null) {
            dependencyManager.undeployDependencies();
        }
    }

    /**
     * Sets the manager deploying the automation package dependencies of the open packages. Without it, the
     * dependencies are not shown
     */
    public void setDependencyManager(StudioAutomationPackageDependencyManager dependencyManager) {
        this.dependencyManager = dependencyManager;
    }

    /**
     * @return what the user should be warned of regarding the currently opened automation package, for instance that
     * it belongs to a Java project defining keywords in code. Empty if there is nothing to warn of
     */
    public List<String> getCurrentAutomationPackageWarnings() {
        return currentAutomationPackageWarnings;
    }

    public void setDelegator(StudioDelegator delegator) {
        if (this.delegator != null) {
            throw new IllegalStateException("delegator has already been set");
        }
        this.delegator = delegator;
    }

    @Override
    public String divertExecution(ExecutionParameters executionParams) {
        Path apDir = requireCurrentAutomationPackageDirectory();
        String description = executionParams.getDescription();
        List<String> includedPlanNames = (description == null || description.isBlank()) ? List.of() : List.of(description);
        return executeLocally(new LocalExecutionRequest(apDir, executionParams, includedPlanNames));
    }

    /**
     * Executes an automation package through the configured delegate and returns the id of the launched execution.
     * The package is not necessarily the currently opened one: the AI agent for instance is a packaged automation
     * package of its own, executed against the opened package.
     */
    public String executeLocally(LocalExecutionRequest request) {
        Objects.requireNonNull(delegator, "No StudioDelegator set, the Studio was not started through the CLI launcher");
        logger.info("Launching local execution of {} (plans: {}) for parameters: {}", request.automationPackage(),
            request.includedPlanNames(), Failable.call(() -> new ObjectMapper().writeValueAsString(request.executionParameters())));
        LocalExecutionDelegate delegate = delegator.delegateLocalExecution(request);
        CompletableFuture<String> executionIdFuture = new CompletableFuture<>();
        CompletableFuture.runAsync((() -> {
            try {
                delegate.executePackageAndFillExecutionId(executionIdFuture);
            } catch (Exception e) {
                logger.error(e.getMessage(), e);
                executionIdFuture.completeExceptionally(e);
            }
        }));
        String executionId = executionIdFuture.join();
        logger.info("Launched executionId: {}", executionId);
        return executionId;
    }

    /**
     * @return the dependencies declared by the open package, in declaration order, with the result of their deployment
     */
    public List<StudioDependency> getCurrentAutomationPackageDependencies() {
        requireCurrentAutomationPackageDirectory();
        return (dependencyManager == null) ? List.of() : dependencyManager.getDependencies();
    }

    /**
     * Adds a dependency to the descriptor of the open package, and reloads the package to deploy its dependencies.
     *
     * @param libraryReference the library, {@code null} or blank for none
     * @param project          the target project, {@code null} or blank for the project of the package
     * @throws IllegalArgumentException if a source is invalid
     */
    public synchronized void addDependency(String packageReference, String libraryReference, String project) throws Exception {
        requireCurrentFragmentManager().addDependency(packageReference, libraryReference, project);
        reloadCurrentAutomationPackage();
    }

    /**
     * Replaces a dependency of the descriptor of the open package, and reloads the package to deploy its dependencies.
     *
     * @param index the position of the dependency, see {@link StudioDependency#index()}
     * @throws IllegalArgumentException if the index or a source is invalid
     */
    public synchronized void replaceDependency(int index, String packageReference, String libraryReference, String project) throws Exception {
        requireCurrentFragmentManager().replaceDependency(index, packageReference, libraryReference, project);
        reloadCurrentAutomationPackage();
    }

    /**
     * Removes a dependency from the descriptor of the open package, and reloads the package to deploy its dependencies.
     *
     * @param index the position of the dependency, see {@link StudioDependency#index()}
     * @throws IllegalArgumentException if the index is invalid
     */
    public synchronized void removeDependency(int index) throws Exception {
        requireCurrentFragmentManager().removeDependency(index);
        reloadCurrentAutomationPackage();
    }

    private AutomationPackageYamlFragmentManager requireCurrentFragmentManager() {
        requireCurrentAutomationPackageDirectory();
        return Objects.requireNonNull(currentFragmentManager, "No fragment manager for the open automation package");
    }

    private void reloadCurrentAutomationPackage() throws Exception {
        useAutomationPackageDirectory(requireCurrentAutomationPackageDirectory(), false);
    }

    public Path requireCurrentAutomationPackageDirectory() {
        Path apDir = currentAutomationPackageDirectory;
        if (apDir == null) {
            throw new IllegalStateException("No automation package is currently opened, please open one first");
        }
        return apDir;
    }

    public void setFileResolver(FileResolver fileResolver) {
        this.fileResolver = fileResolver;
    }

    public void addDirectoriesToCleanupOnShutdown(Path... directories) {
        for (Path directory : Objects.requireNonNull(directories)) {
            this.directoriesToCleanupOnShutdown.add(Objects.requireNonNull(directory));
            if (logger.isDebugEnabled()) {
                logger.debug("Registering directory for cleanup on shutdown: {}", directory.toAbsolutePath());
            }
        }
    }

    public void setStartupAwaitFuture(CompletableFuture<Void> startupAwaitFuture) {
        this.startupAwaitFuture = startupAwaitFuture;
    }

    public void setShutdownAwaitFuture(CompletableFuture<Void> shutdownAwaitFuture) {
        this.shutdownAwaitFuture = shutdownAwaitFuture;
    }

    public void onStartupFinished() {
        if (startupAwaitFuture != null) {
            startupAwaitFuture.complete(null);
            startupAwaitFuture = null;
        }
    }

    public void onShutdown() {
        logger.info("Shutting down, performing cleanup tasks");
        if (dependencyManager != null) {
            dependencyManager.undeployDependencies();
        }
        for (Path directory : directoriesToCleanupOnShutdown) {
            if (!Files.isDirectory(directory)) {
                logger.warn("Directory {} is not a usable directory, unable to cleanup", directory.toAbsolutePath());
            }
            try {
                logger.debug("Cleaning up directory {}", directory.toAbsolutePath());
                FileUtils.deleteDirectory(directory.toFile());
            } catch (Exception e) {
                logger.error("Error while deleting directory {}", directory.toAbsolutePath(), e);
            }
        }
        // We're intentionally doing the cleanup above even on error, otherwise we would leak temporary directories.
        if (startupAwaitFuture != null) {
            startupAwaitFuture.completeExceptionally(new RuntimeException("Unexpected shutdown while starting up. Consult the log for error details."));
        }
        if (shutdownAwaitFuture != null) {
            logger.debug("Completing shutdown-await future");
            shutdownAwaitFuture.complete(null);
        }
    }

    /**
     * Executes the currently opened automation package on a remote Step controller and returns the executions this
     * started, one per plan unless the plans are wrapped into a single test set. Options left null in the request
     * fall back to what is configured in the CLI properties.
     */
    public List<RemoteExecution> executeRemote(RemoteExecutionRequest request) throws Exception {
        return requireDelegator().executeOnStep(requireCurrentAutomationPackageDirectory(), request);
    }

    /**
     * Deploys the currently opened automation package to a remote Step controller. Options left null in the
     * request fall back to what is configured in the CLI properties.
     */
    public AutomationPackageUpdateResult deployRemote(RemoteDeploymentRequest request) throws Exception {
        return requireDelegator().deploy(requireCurrentAutomationPackageDirectory(), request);
    }

    /**
     * Returns the options that remote executions and deployments fall back to, as configured in the CLI properties.
     */
    public RemoteDefaults remoteDefaults() {
        return requireDelegator().remoteDefaults();
    }

    /**
     * Returns the local agent provisioning options configured in the CLI properties, or the default ones when the
     * Studio was not started through the CLI launcher.
     */
    public LocalAgentProvisioningConfiguration localAgentConfiguration() {
        return delegator != null ? delegator.localAgentConfiguration() : new LocalAgentProvisioningConfiguration();
    }

    private StudioDelegator requireDelegator() {
        return Objects.requireNonNull(delegator, "No StudioDelegator set, the Studio was not started through the CLI launcher");
    }

    /**
     * This is a trivial class allowing to influence startup behavior by providing one-shot hooks for lifecycle events.
     * This is as simple as can be, no synchronization or access control is enforced (nor required) here; Currently
     * only the EE variant defines additional hooks by directly manipulating the exposed data.
     */
    public static class StartupHooks {

        public final List<Consumer<Configuration>> onConfigure = new ArrayList<>();
    }

}
