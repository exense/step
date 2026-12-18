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
package step.cli;

import step.automation.packages.AutomationPackageUpdateResult;
import step.automation.packages.client.AutomationPackageClientException;
import step.automation.packages.client.RemoteAutomationPackageClientImpl;
import step.cli.parameters.ApDeployParameters;

public class DeployAutomationPackageTool extends AbstractCliTool<ApDeployParameters> {

    /**
     * Default max time (in seconds) to wait for the deployment to complete when no explicit timeout is configured.
     */
    public static final int DEFAULT_DEPLOYMENT_TIMEOUT_SECONDS = 300;

    public DeployAutomationPackageTool(String url, ApDeployParameters params) {
        super(url, params);
    }

    public AutomationPackageUpdateResult execute() throws StepCliExecutionException {
        parameters.validate();
        try (RemoteAutomationPackageClientImpl automationPackageClient = createRemoteAutomationPackageClient()) {
            int deploymentTimeoutSeconds = parameters.getDeploymentTimeout() != null
                ? parameters.getDeploymentTimeout() : DEFAULT_DEPLOYMENT_TIMEOUT_SECONDS;

            AutomationPackageUpdateResult updateResult;
            String mavenAutomationPackageXml = null;
            if (parameters.getAutomationPackageMavenArtifact() != null) {
                mavenAutomationPackageXml = createMavenArtifactXml(parameters.getAutomationPackageMavenArtifact());
            }
            String mavenPackageLibraryXml = null;
            if (parameters.getLibraryMavenArtifact() != null) {
                mavenPackageLibraryXml = createMavenArtifactXml(parameters.getLibraryMavenArtifact());
            }

            try {
                updateResult = automationPackageClient.createOrUpdateAutomationPackage(
                    createPackageSource(parameters.getAutomationPackageFile(), mavenAutomationPackageXml),
                    createLibrarySource(parameters.getLibraryFile(), mavenPackageLibraryXml, parameters.getManagedLibraryName()),
                    parameters.getVersionName(), parameters.getActivationExpression(),
                    parameters.getPlansAttributes(), parameters.getKeywordsAttributes(),
                    parameters.getTokenSelectionCriteria(), parameters.getExecuteKeywordsOnController(),
                    parameters.getDependenciesProjectName(), parameters.getAsync(), parameters.getForceRefreshOfSnapshots(),
                    deploymentTimeoutSeconds * 1000L
                );

                if (updateResult != null && updateResult.getId() != null) {
                    logInfo("Automation package successfully uploaded. With status " + updateResult.getStatus() + ". Id: " + updateResult.getId() +
                        (updateResult.getWarnings().isEmpty() ? "" : ". Warnings: " + updateResult.getWarnings()), null);
                    return updateResult;
                } else {
                    throw new StepCliExecutionException("Unexpected response from Step. The returned automation package id is null. Please check the controller logs.");
                }
            } catch (AutomationPackageClientException e) {
                throw new StepCliExecutionException("Error while uploading automation package to Step: " + e.getMessage());
            }
        } catch (StepCliExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw logAndThrow("Unexpected error while uploading automation package to Step", e);
        }
    }
}
