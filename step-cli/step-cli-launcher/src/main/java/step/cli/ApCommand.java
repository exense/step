package step.cli;

import picocli.CommandLine;
import step.agents.provisioning.local.LocalAgentProvisioningConfiguration;
import step.automation.packages.AutomationPackageArchive;
import step.automation.packages.AutomationPackageDirectoryArchiver;
import step.automation.packages.AutomationPackageFromFolderProvider;
import step.automation.packages.AutomationPackageReadingException;
import step.cli.parameters.ApDeployParameters;
import step.cli.parameters.ApExecuteParameters;
import step.core.Constants;
import step.core.maven.MavenArtifactIdentifier;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;

import static picocli.CommandLine.Option.NULL_VALUE;

@CommandLine.Command(name = ApCommand.COMMAND_NAME,
    description = "The CLI interface to manage automation packages in Step",
    version = Constants.STEP_VERSION_STRING,
    mixinStandardHelpOptions = true, usageHelpAutoWidth = true,
    subcommands = {ApCommand.ApDeployCommand.class, ApCommand.ApExecuteCommand.class, CommandLine.HelpCommand.class}
)
public class ApCommand extends BaseCommand {
    public static final String COMMAND_NAME = "ap";


    public static abstract class AbstractApCommand extends StepConsole.AbstractStepCommand {

        @CommandLine.Option(names = {"-p", "--package"}, paramLabel = "<Package>", description = "The path to the automation-package.yaml file, directory or the archive containing it. Also supports maven coordinates (mvn:groupId:artefactId:version[:classifier:type]).")
        protected String apFile;

        @CommandLine.Option(names = {"-l", "--library"}, paramLabel = "<Library>", description = "The file path, maven coordinate (mvn:groupId:artefactId:version[:classifier:type]), or the name of an existing managed library (example managed:MY_COMMON_LIBRARY).")
        protected String library;

        /**
         * If the param points to the directory, prepares the zipped AP file with .stz extension.
         * Otherwise, if the param is a simple file, just returns this file
         *
         * @param param the source of AP
         */
        protected static File prepareFile(String param, String entityNameForLog, boolean checkApDirectory) {
            try {
                File file = null;
                if (param == null) {
                    // use the current directory by default
                    file = new File(new File("").getAbsolutePath());
                } else {
                    file = new File(param);
                }
                StepConsole.log.info("The {} is {}", entityNameForLog, file.getAbsolutePath());

                if (file.isDirectory()) {
                    // check if the directory is AP (contains the yaml descriptor)
                    if (checkApDirectory) {
                        checkApDirectory(file);
                    }

                    File archive = AutomationPackageDirectoryArchiver.pack(file);
                    // The archive is in a temporary directory of its own. Registered in this order, the archive is
                    // deleted before its directory
                    archive.getParentFile().deleteOnExit();
                    archive.deleteOnExit();
                    StepConsole.log.info("Prepared AP archive: {}", archive.getAbsolutePath());
                    return archive;
                } else {
                    return file;
                }
            } catch (IOException ex) {
                throw new StepCliExecutionException("Unable to prepare automation package file", ex);
            }
        }

        protected File prepareApFile(String param) {
            return prepareFile(param, "automation package", true);
        }

        protected File preparePackageLibraryFile(String param) {
            return prepareFile(param, "package library", false);
        }

        private static void checkApDirectory(File param) throws IOException {
            // package library is not required here, because we only need to check the automation package descriptor
            try (AutomationPackageFromFolderProvider apProvider = new AutomationPackageFromFolderProvider(param, null);
                 AutomationPackageArchive apArchive = apProvider.getAutomationPackageArchive()) {
                if (!apArchive.hasAutomationPackageDescriptor()) {
                    throw new StepCliExecutionException("The AP directory " + param.getAbsolutePath() + " doesn't contain the AP descriptor file");
                }
            } catch (AutomationPackageReadingException e) {
                throw new StepCliExecutionException("Unable to read automation package from directory " + param.getAbsolutePath(), e);

            }
        }
    }

    @CommandLine.Command(name = "deploy",
        description = "The CLI interface to deploy automation packages in Step",
        version = Constants.STEP_VERSION_STRING,
        mixinStandardHelpOptions = true, usageHelpAutoWidth = true,
        subcommands = {CommandLine.HelpCommand.class}
    )
    public static class ApDeployCommand extends AbstractApCommand {

        public static final String VERSION_NAME = "--versionName";
        public static final String FORCE_REFRESH_OF_SNAPSHOTS = "--forceRefreshOfSnapshots";
        public static final String PLANS_ATTRIBUTES = "--plansAttributes";
        public static final String KEYWORDS_ATTRIBUTES = "--keywordsAttributes";
        public static final String TOKEN_SELECTION_CRITERIA = "--tokenSelectionCriteria";
        public static final String EXECUTE_KEYWORDS_ON_CONTROLLER = "--executeKeywordsOnController";
        public static final String DEPENDENCIES_PROJECT_NAME = "--dependenciesProjectName";

        @CommandLine.Option(names = {"--async"}, defaultValue = "false", showDefaultValue = CommandLine.Help.Visibility.ALWAYS,
            description = "Updating an existing package while executions based on it are running will be delayed until these executions end. With this property set to true, the deployment will not wait in case of such delayed updates and will return as soon as the update has been scheduled.")
        protected boolean async;

        @CommandLine.Option(names = {VERSION_NAME}, description = "Optionally set the version of this automation package. This allows to deploy and use multiple versions of the same package on Step. If a version is set, them the activation expression is required too.")
        protected String versionName;

        @CommandLine.Option(names = {"--activationExpression"}, description = "When deploying multiple versions of the same package (see \"apVersion\"), the expression is used to select the proper versions during the execution of plans. Example: \"env == PROD\"")
        protected String activationExpression;

        @CommandLine.Option(names = {FORCE_REFRESH_OF_SNAPSHOTS}, defaultValue = "false",
            description = "To force the refresh of snapshot content when available in the remote repository, this will trigger reloading all automation packages using the same snapshot artefact in case of update.")
        protected boolean forceRefreshOfSnapshots;

        @CommandLine.Option(names = {"--deployment-timeout"}, defaultValue = "300", showDefaultValue = CommandLine.Help.Visibility.ALWAYS,
            description = "Maximum duration in seconds to wait for the deployment to complete on the server. The deployment runs asynchronously and is polled until completion; if it does not complete within this timeout the command fails (note that on the server, the deployment will still continue to run until deployment succeeds or fails).")
        protected int deploymentTimeout;

        @CommandLine.Option(names = {PLANS_ATTRIBUTES}, defaultValue = NULL_VALUE, showDefaultValue = CommandLine.Help.Visibility.ALWAYS,
            description = "The attributes to be applied to all the plans of this package, corresponding to custom screen inputs defined for the plans. Example: --plansAttributes=\"app=myApp|team=core\".",
            split = "\\|", splitSynopsisLabel = "|")
        protected Map<String, String> plansAttributes;

        @CommandLine.Option(names = {KEYWORDS_ATTRIBUTES}, defaultValue = NULL_VALUE, showDefaultValue = CommandLine.Help.Visibility.ALWAYS,
            description = "The attributes to be applied to all the keywords of this package, corresponding to custom screen inputs defined for the keywords. Example: --keywordsAttributes=\"app=myApp|team=core\".",
            split = "\\|", splitSynopsisLabel = "|")
        protected Map<String, String> keywordsAttributes;

        @CommandLine.Option(names = {TOKEN_SELECTION_CRITERIA}, description = "The token selection criteria to be applied to all the keywords of this package, i.e. the attributes an agent token must have for the keywords to be routed to it. Example: --tokenSelectionCriteria=\"os=linux|team=core\".",
            split = "\\|", splitSynopsisLabel = "|")
        protected Map<String, String> tokenSelectionCriteria;

        @CommandLine.Option(names = {EXECUTE_KEYWORDS_ON_CONTROLLER}, defaultValue = "false", showDefaultValue = CommandLine.Help.Visibility.ALWAYS,
            description = "Forces all keywords in this package to execute locally on the controller rather than on an agent. Keywords already configured individually to run locally, or that are composite keywords, will always run locally regardless of this setting.")
        protected boolean executeKeywordsOnController;

        @CommandLine.Option(names = {DEPENDENCIES_PROJECT_NAME}, description = "Step Enterprise only: the project to deploy the dependencies of this package in. "
            + "It must be the project of the package (default) or a global project. All the dependencies are deployed in the same project.")
        protected String dependenciesProjectName;

        @Override
        public Integer call() throws Exception {
            super.call();
            handleApDeployCommand();
            return 0;
        }

        protected void handleApDeployCommand() {
            checkAll();
            MavenArtifactIdentifier apMavenArtifact = getMavenArtifact(apFile);
            MavenArtifactIdentifier packageLibraryMavenArtifact = getMavenArtifact(library);
            String managedLibraryName = getManagedLibraryName(library);

            ApDeployParameters params = new ApDeployParameters()
                .setAsync(async)
                .setDeploymentTimeout(deploymentTimeout)
                .setForceRefreshOfSnapshots(forceRefreshOfSnapshots)
                .setAutomationPackageMavenArtifact(apMavenArtifact)
                .setAutomationPackageFile(apMavenArtifact != null ? null : prepareApFile(apFile))
                .setStepProjectName(getStepProjectName())
                .setAuthToken(getAuthToken())
                .setVersionName(versionName)
                .setActivationExpression(activationExpression)
                .setPlansAttributes(plansAttributes)
                .setKeywordsAttributes(keywordsAttributes)
                .setTokenSelectionCriteria(tokenSelectionCriteria)
                .setExecuteKeywordsOnController(executeKeywordsOnController)
                .setDependenciesProjectName(dependenciesProjectName)
                .setlibraryMavenArtifact(packageLibraryMavenArtifact)
                .setManagedLibraryName(managedLibraryName)
                .setLibraryFile(packageLibraryMavenArtifact != null || managedLibraryName != null || library == null || library.isEmpty() ? null : preparePackageLibraryFile(library));
            executeTool(stepUrl, params);
        }

        // for tests
        protected void executeTool(final String stepUrl, ApDeployParameters params) {
            new DeployAutomationPackageTool(stepUrl, params).execute();
        }
    }

    @CommandLine.Command(name = "execute",
        description = "The CLI interface to execute automation packages in Step",
        version = Constants.STEP_VERSION_STRING,
        mixinStandardHelpOptions = true, usageHelpAutoWidth = true,
        subcommands = {CommandLine.HelpCommand.class})
    public static class ApExecuteCommand extends AbstractApCommand implements Callable<Integer> {

        public static final String EP_DESCRIPTION_KEY = "executionParameters";

        @CommandLine.Option(names = {"--executionTimeoutS"}, defaultValue = "3600", description = "Maximum time in seconds to wait for executions completeness")
        protected Integer executionTimeoutS;

        @CommandLine.Option(names = {"--async"}, defaultValue = "false", showDefaultValue = CommandLine.Help.Visibility.ALWAYS,
            description = "Whether to wait for execution completeness")
        protected boolean async;

        @CommandLine.Option(names = {"--includePlans"}, description = "The comma separated list of plans to be executed",
            split = ",", splitSynopsisLabel = ",")
        protected List<String> includePlans;

        @CommandLine.Option(names = {"--excludePlans"}, description = "The comma separated list of plans to be excluded from execution",
            split = ",", splitSynopsisLabel = ",")
        protected List<String> excludePlans;

        @CommandLine.Option(names = {"--includeCategories"}, description = "The comma separated list of categories to be executed",
            split = ",", splitSynopsisLabel = ",")
        protected List<String> includeCategories;

        @CommandLine.Option(names = {"--excludeCategories"}, description = "The comma separated list of categories to be excluded from execution",
            split = ",", splitSynopsisLabel = ",")
        protected List<String> excludeCategories;

        @CommandLine.Option(names = {LOCAL}, defaultValue = "false", description = "To execute the Automation Package locally ", showDefaultValue = CommandLine.Help.Visibility.ALWAYS)
        protected boolean local;

        @CommandLine.Option(names = {"--wrapIntoTestSet"}, defaultValue = "false", description = "To wrap all executed plans into the single test set", showDefaultValue = CommandLine.Help.Visibility.ALWAYS)
        protected boolean wrapIntoTestSet;

        @CommandLine.Option(names = {"--numberOfThreads"}, description = "Max number of threads to be used for execution in case of wrapped test set")
        protected Integer numberOfThreads;

        @CommandLine.Option(names = {"--reportType"}, description = "The type of execution report to be generated, repeat the option for several reports. "
            + "Supported report types: junit (output to file by default), aggregated, tree, live (local executions only, each report node printed as it starts and ends), "
            + "all of them output to stdout by default. Also (optional) you can specify the output destination, quoted for the shell: --reportType=\"junit;output=file,stdout\". "
            + "Local executions print the live report to stdout when no report type is given.")
        protected List<String> reportType;

        @CommandLine.Option(names = {"--reportDir"}, description = "The local directory to store generated execution reports and saved attachments, "
            + "in a new subdirectory for each run named after the time it started", defaultValue = "reports")
        protected File reportDir;

        @CommandLine.Option(names = {"--saveAttachments"}, defaultValue = "false",
            description = "Write the attachments of the executed report nodes, such as screenshots, the stack traces of technical errors "
                + "or the files the keywords stream while running, "
                + "to the attachments directory of the run in --reportDir, along with an index of the nodes they belong to. Currently supported for local executions only.",
            showDefaultValue = CommandLine.Help.Visibility.ALWAYS)
        protected boolean saveAttachments;

        @CommandLine.Option(descriptionKey = EP_DESCRIPTION_KEY, names = {"-ep", "--executionParameters"}, description = "Set execution parameters for local and remote executions ", split = "\\|", splitSynopsisLabel = "|")
        protected Map<String, String> executionParameters;

        // Local execution only. Like every option, these can also be set in ~/stepcli.properties or in a file passed
        // with --config, which is the only practical way to configure the Windows executable.

        @CommandLine.Option(names = {"--localAgentJava"}, paramLabel = "<Path>",
            description = "Local execution only. The directory of an installed Step Java agent to use instead of the one embedded in the CLI.")
        protected Path localAgentJava;

        @CommandLine.Option(names = {"--localAgentNode"}, paramLabel = "<Path>",
            description = "Local execution only. The directory of an installed Step Node.js agent to use instead of the one embedded in the CLI. "
                + "Either the step-node-agent package itself or a directory containing it in node_modules.")
        protected Path localAgentNode;

        @CommandLine.Option(names = {"--localAgentDotNet"}, paramLabel = "<Path>",
            description = "Local execution only. The directory of an installed Step .NET agent, which is never installed by the CLI. "
                + "Either the agent distribution or its bin directory. Defaults to the STEP_DOTNET_AGENT_HOME environment variable.")
        protected Path localAgentDotNet;

        @CommandLine.Option(names = {"--localAgentWorkDir"}, paramLabel = "<Path>",
            description = "Local execution only. The directory the local agents are installed and run in. Defaults to a folder in the system temporary directory.")
        protected Path localAgentWorkDir;

        @CommandLine.Option(names = {"--localAgentMaxTokens"}, paramLabel = "<Count>",
            description = "Local execution only. The number of keywords a local agent can run in parallel. "
                + "Every local agent is started with this number of tokens and shared by all the plans executed.",
            showDefaultValue = CommandLine.Help.Visibility.ALWAYS,
            defaultValue = "" + LocalAgentProvisioningConfiguration.DEFAULT_MAX_TOKENS_PER_AGENT)
        protected Integer localAgentMaxTokens;

        @CommandLine.Option(names = {"--localAgentStartTimeout"}, paramLabel = "<Seconds>",
            description = "Local execution only. How long to wait for a local agent to start and connect.",
            showDefaultValue = CommandLine.Help.Visibility.ALWAYS,
            defaultValue = "" + LocalAgentProvisioningConfiguration.DEFAULT_START_TIMEOUT_SECONDS)
        protected Integer localAgentStartTimeout;

        @CommandLine.Option(names = {"--localAgentVmArgs"}, paramLabel = "<Arg>",
            description = "Local execution only. An additional JVM argument for the local Java agent, for instance to attach a debugger to a keyword. "
                + "Repeat the option to pass several arguments (--localAgentVmArgs=-Xms1g --localAgentVmArgs=-Xmx4g). Wrap in double quotes"
                + " arguments containing spaces.")
        protected List<String> localAgentVmArgs;

        @Override
        public Integer call() throws Exception {
            super.call();

            // The tricky way to take default values for execution parameters
            // We run the command without any arguments, but with pre-configured default values provider,
            // which will take default values from .properties files specified in original command.
            // After that we can look up the executionParameters in ApExecuteCommand and add them to non-default in our current command
            StepDefaultValuesProvider customDefaultValuesProvider = getStepDefaultValuesProvider();
            if (this.executionParameters == null) {
                this.executionParameters = new HashMap<>();
            }
            if (customDefaultValuesProvider != null) {
                ApExecuteCommand defaultExecutionParametersLookup = new ApExecuteCommand();
                CommandLine clForLookup = new CommandLine(defaultExecutionParametersLookup).setDefaultValueProvider(customDefaultValuesProvider);
                try {
                    clForLookup.parseArgs();
                } catch (CommandLine.ParameterException ex) {
                    try {
                        return clForLookup.getParameterExceptionHandler().handleParseException(ex, new String[]{});
                    } catch (Exception handlerException) {
                        // exception during exception handling
                        throw new RuntimeException("Unexpected exception", ex);
                    }
                }

                if (defaultExecutionParametersLookup.executionParameters != null) {
                    // apply default execution parameters from config files
                    for (Map.Entry<String, String> defaultEp : defaultExecutionParametersLookup.executionParameters.entrySet()) {
                        this.executionParameters.putIfAbsent(defaultEp.getKey(), defaultEp.getValue());
                    }
                }
            }

            StepConsole.log.info("Execute automation package with parameters: {}", executionParameters);
            if (!local) {
                handleApRemoteExecuteCommand();
            } else {
                handleApLocalExecuteCommand();
            }
            return 0;
        }

        private void handleApLocalExecuteCommand() {
            if (MavenArtifactIdentifier.isMvnIdentifierShortString(apFile) ||
                MavenArtifactIdentifier.isMvnIdentifierShortString(library)) {
                throw new StepCliExecutionException("Maven artefacts are not supported for local executions");
            }
            File file = prepareApFile(apFile);
            if (file == null) {
                throw new StepCliExecutionException("AP file is not defined");
            }

            List<ExecuteAutomationPackageTool.Report> reports = parseReportsParams();

            File packageLibraryFile = null;
            if (library != null && !library.isEmpty()) {
                packageLibraryFile = preparePackageLibraryFile(library);
            }

            executeLocally(file, packageLibraryFile, includePlans, excludePlans, includeCategories, excludeCategories,
                executionParameters, buildLocalAgentConfiguration(), reports != null ? reports : LocalReports.DEFAULT_REPORTS,
                reportDir, saveAttachments);
        }

        protected LocalAgentProvisioningConfiguration buildLocalAgentConfiguration() {
            LocalAgentProvisioningConfiguration configuration = new LocalAgentProvisioningConfiguration()
                .setJavaAgentPath(localAgentJava)
                .setNodeAgentPath(localAgentNode)
                .setDotNetAgentPath(localAgentDotNet)
                .setWorkDirectory(localAgentWorkDir)
                .setJavaAgentVmArgs(localAgentVmArgs)
                // Verbose prints what the agents log, debug additionally raises the level they log at
                .setVerbose(verbose)
                .setDebug(debug);
            if (localAgentMaxTokens != null) {
                configuration.setMaxTokensPerAgent(localAgentMaxTokens);
            }
            if (localAgentStartTimeout != null) {
                configuration.setAgentStartTimeout(Duration.ofSeconds(localAgentStartTimeout));
            }
            return configuration;
        }

        protected void executeLocally(File file, File libFile, List<String> includePlans, List<String> excludePlans, List<String> includeCategories,
                                      List<String> excludeCategories, Map<String, String> executionParameters,
                                      LocalAgentProvisioningConfiguration localAgentConfiguration,
                                      List<ExecuteAutomationPackageTool.Report> reports, File reportDir, boolean saveAttachments) {
            new ApLocalExecuteCommandHandler().execute(file, libFile, includePlans, excludePlans, includeCategories,
                excludeCategories, executionParameters, localAgentConfiguration, reports, reportDir, saveAttachments);
        }

        public void checkStepUrlRequired() {
            checkRequiredParam(spec, stepUrl, STEP_URL_SHORT, STEP_URL, LOCAL);
        }

        protected void handleApRemoteExecuteCommand() {
            checkAll();

            if (saveAttachments) {
                throw new StepCliExecutionException("Saving the attachments is only supported for local executions");
            }

            List<ExecuteAutomationPackageTool.Report> reports = parseReportsParams();
            MavenArtifactIdentifier apMavenArtifact = getMavenArtifact(apFile);
            MavenArtifactIdentifier packageLibMavenArtifact = getMavenArtifact(library);
            String managedLibraryName = getManagedLibraryName(library);

            executeRemotely(stepUrl,
                new ApExecuteParameters()
                    .setAutomationPackageFile(apMavenArtifact != null ? null : prepareApFile(apFile))
                    .setAutomationPackageMavenArtifact(apMavenArtifact)
                    .setLibraryFile(packageLibMavenArtifact != null || managedLibraryName != null || library == null || library.isEmpty() ? null : preparePackageLibraryFile(library))
                    .setlibraryMavenArtifact(packageLibMavenArtifact)
                    .setManagedLibraryName(managedLibraryName)
                    .setStepProjectName(getStepProjectName())
                    .setUserId(stepUser)
                    .setAuthToken(getAuthToken())
                    .setExecutionParameters(executionParameters)
                    .setExecutionResultTimeoutS(executionTimeoutS)
                    .setWaitForExecution(!async)
                    .setEnsureExecutionSuccess(true)
                    .setIncludePlans(includePlans)
                    .setExcludePlans(excludePlans)
                    .setIncludeCategories(includeCategories)
                    .setExcludeCategories(excludeCategories)
                    .setWrapIntoTestSet(wrapIntoTestSet)
                    .setNumberOfThreads(numberOfThreads)
                    .setReports(reports)
                    .setReportOutputDir(reportDir)
            );
        }

        protected List<ExecuteAutomationPackageTool.Report> parseReportsParams() {
            List<ExecuteAutomationPackageTool.Report> reports = null;
            if (reportType != null && !reportType.isEmpty()) {
                reports = new ArrayList<>();
                for (String reportOption : reportType) {
                    String[] params = reportOption.split(";");
                    ExecuteAutomationPackageTool.ReportType reportTypeValue = null;
                    List<ExecuteAutomationPackageTool.ReportOutputMode> outputModes = null;
                    for (String param : params) {
                        String[] paramAndValue = param.split("=");
                        if (paramAndValue.length < 1) {
                            throw new StepCliExecutionException("Missing CLI param value: " + Arrays.toString(paramAndValue));
                        } else if (paramAndValue.length == 1) {
                            // unnamed parameter means the 'reportType'
                            reportTypeValue = ExecuteAutomationPackageTool.ReportType.valueOf(paramAndValue[0]);
                        } else if (paramAndValue[0].equalsIgnoreCase("output")) {
                            outputModes = Arrays.stream(paramAndValue[1].split(","))
                                .map(ExecuteAutomationPackageTool.ReportOutputMode::valueOf)
                                .collect(Collectors.toList());
                        }
                    }
                    if (reportTypeValue == null) {
                        throw new StepCliExecutionException("Unrecognized report type: " + reportOption);
                    } else if (outputModes == null) {
                        reports.add(new ExecuteAutomationPackageTool.Report(reportTypeValue));
                    } else {
                        reports.add(new ExecuteAutomationPackageTool.Report(reportTypeValue, outputModes));
                    }
                }
            }
            return reports;
        }

        // for tests
        protected void executeRemotely(final String stepUrl,
                                       ApExecuteParameters params) {
            new ExecuteAutomationPackageTool(stepUrl, params).execute();
        }

    }
}
