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

import ch.exense.commons.app.Configuration;
import org.apache.poi.ss.formula.functions.T;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.automation.packages.deserialization.AutomationPackageSerializationRegistry;
import step.automation.packages.model.ScriptAutomationPackageKeyword;
import step.automation.packages.yaml.AutomationPackageDescriptorReader;
import step.automation.packages.yaml.AutomationPackageYamlFragmentManager;
import step.automation.packages.yaml.model.AutomationPackageDescriptorYaml;
import step.automation.packages.yaml.model.AutomationPackageFragmentYaml;
import step.automation.packages.yaml.model.YamlAutomationPackageDependency;
import step.core.plans.Plan;
import step.core.yaml.YamlMetadata;
import step.core.yaml.deserialization.PatchableYamlList;
import step.core.yaml.deserialization.PatchableYamlPrimitive;
import step.functions.Function;
import step.plans.automation.YamlPlainTextPlan;
import step.plans.nl.RootArtefactType;
import step.plans.nl.parser.PlanParser;
import step.plans.parser.yaml.YamlPlanReader;
import step.repositories.parser.StepsParser;
import step.resources.ResourceManager;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static step.core.Constants.STEP_YAML_SCHEMA_VERSION;

/**
 * Designed to read the automation package content from some source (for instance, from jar archive).
 * It is important that the {@link AutomationPackageReader} doesn't affect the global context, i.e. it doesn't persist any plan, keyword or resource.
 * Instead of this, it prepares the {@link AutomationPackageContent} with for instance {@link ScriptAutomationPackageKeyword}
 * containing the draft instances of {@link Function}, without any references to uploaded resources (because
 * these resources are not stored yet).
 */
public abstract class AutomationPackageReader<T extends AutomationPackageArchive> {
    private static final Logger logger = LoggerFactory.getLogger(AutomationPackageReader.class);
    public static final String AP_VERSION_SEPARATOR = ".";
    private final PlanParser planTextPlanParser;
    protected String jsonSchemaPath;
    protected final AutomationPackageHookRegistry hookRegistry;
    private final AutomationPackageSerializationRegistry serializationRegistry;
    protected AutomationPackageDescriptorReader descriptorReader;
    protected final Class<? extends AutomationPackageArchive> automationPackageArchiveClass;

    public AutomationPackageReader(String jsonSchemaPath, AutomationPackageHookRegistry hookRegistry,
                                   AutomationPackageSerializationRegistry serializationRegistry,
                                   Configuration configuration, Class<? extends AutomationPackageArchive> automationPackageArchiveClass) {
        this.jsonSchemaPath = jsonSchemaPath;
        this.hookRegistry = hookRegistry;
        this.serializationRegistry = serializationRegistry;
        this.planTextPlanParser = new PlanParser(configuration);
        this.automationPackageArchiveClass = automationPackageArchiveClass;
    }

    public AutomationPackageArchive createAutomationPackageArchive(File automationPackageFile, File keywordLibFile, String defaultName) {
        try {
            Constructor<? extends AutomationPackageArchive> declaredConstructor = automationPackageArchiveClass.getDeclaredConstructor(File.class, File.class, String.class);
            return declaredConstructor.newInstance(automationPackageFile, keywordLibFile, defaultName);
        } catch (NoSuchMethodException | InstantiationException | IllegalAccessException | InvocationTargetException e) {
            throw new IllegalArgumentException("The constructor for type " + getAutomationPackageType() + " is invalid", e);
        }
    }

    abstract public boolean isValidForFile(File file);

    abstract public String getAutomationPackageType();

    abstract public List<String> getSupportedFileTypes();

    public AutomationPackageContent readAutomationPackage(T automationPackageArchive, String apVersion) throws AutomationPackageReadingException {
        return this.readAutomationPackage(automationPackageArchive, apVersion, true);
    }

    /**
     * @param scanAnnotations true if it is required to include annotated java keywords and plans as well as located in yaml descriptor
     */
    public AutomationPackageContent readAutomationPackage(T automationPackageArchive, String apVersion, boolean scanAnnotations) throws AutomationPackageReadingException {
        try {
            if (automationPackageArchive.hasAutomationPackageDescriptor()) {
                try (InputStream yamlInputStream = automationPackageArchive.getDescriptorYaml()) {
                    AutomationPackageDescriptorYaml descriptorYaml = getOrCreateDescriptorReader().readAutomationPackageDescriptor(yamlInputStream,
                        Objects.toString(automationPackageArchive.getDescriptorYamlUrl(), null), automationPackageArchive.getAutomationPackageName());
                    return buildAutomationPackage(descriptorYaml, automationPackageArchive, apVersion, scanAnnotations);
                }
            } else if (scanAnnotations) {
                return buildAutomationPackage(null, automationPackageArchive, apVersion, scanAnnotations);
            } else {
                return null;
            }
        } catch (IOException ex) {
            throw new AutomationPackageReadingException("Unable to read the automation package", ex);
        }
    }

    protected AutomationPackageContent buildAutomationPackage(AutomationPackageDescriptorYaml descriptor, T archive, String apVersion,
                                                              boolean scanAnnotations) throws AutomationPackageReadingException {
        AutomationPackageContent res = newContentInstance();
        String baseName = resolveName(descriptor, archive);
        res.setBaseName(baseName);
        res.setName(resolveUniqueName(baseName, apVersion));
        if (descriptor != null) {
            res.setMetadata(descriptor.getMetadata());
            res.setDependencies(readDependencies(descriptor));
        }

        if (scanAnnotations) {
            fillAutomationPackageWithAnnotatedKeywordsAndPlans(archive, res);
        }

        // apply imported fragments recursively
        if (descriptor != null) {
            fillAutomationPackageWithImportedFragments(res, descriptor, archive, new HashSet<>());
        }
        return res;
    }

    private List<AutomationPackageDependencyDeclaration> readDependencies(AutomationPackageDescriptorYaml descriptor) throws AutomationPackageReadingException {
        List<AutomationPackageDependencyDeclaration> dependencies = new ArrayList<>();
        for (YamlAutomationPackageDependency yamlDependency : descriptor.getDependencies()) {
            try {
                dependencies.add(yamlDependency.toDeclaration());
            } catch (IllegalArgumentException e) {
                throw new AutomationPackageReadingException("Invalid dependency in the automation package descriptor: " + e.getMessage(), e);
            }
        }
        return dependencies;
    }

    private String resolveName(AutomationPackageDescriptorYaml descriptor, T archive) throws AutomationPackageReadingException {
        String finalName;
        if (descriptor != null) {
            finalName = descriptor.getName().getValue();
        } else {
            finalName = Objects.requireNonNullElse(archive.getAutomationPackageName(), "local-automation-package");
        }
        return validatePackageName(finalName);
    }

    /**
     * Validates and normalizes package name to ensure it's safe for use in Groovy expressions.
     *
     * @param name The package name to validate
     * @return A normalized, safe package name
     * @throws IllegalArgumentException if the name cannot be normalized safely
     */
    private String validatePackageName(String name) throws AutomationPackageReadingException {
        if (name == null || name.trim().isEmpty()) {
            throw new AutomationPackageReadingException("Package name cannot be null or empty");
        }
        // Check for characters that could break Groovy expressions
        if (name.contains("'") || name.contains("\\")) {
            throw new AutomationPackageReadingException(
                "Package name contains unsafe characters: " + name +
                    ". Simple quote and backslash characters are not allowed."
            );
        }
        return name;
    }

    private String resolveUniqueName(String baseName, String apVersion) {
        String finalName = baseName;
        if (apVersion != null && !apVersion.isEmpty()) {
            finalName += AP_VERSION_SEPARATOR;
            finalName += apVersion;
        }
        return finalName;
    }

    protected AutomationPackageContent newContentInstance() {
        return new AutomationPackageContent();
    }

    abstract protected void fillAutomationPackageWithAnnotatedKeywordsAndPlans(T archive, AutomationPackageContent res) throws AutomationPackageReadingException;

    public AutomationPackageYamlFragmentManager getAutomationPackageYamlFragmentManager(T archive, ResourceManager resourceManager, boolean upgrade) throws AutomationPackageReadingException {
        AutomationPackageDescriptorReader reader = getOrCreateDescriptorReader();
        URL descriptorUrl = archive.getDescriptorYamlUrl();
        try (InputStream inputStream = AutomationPackageArchive.openStreamWithoutCaching(descriptorUrl)) {
            // A version must be declared in the descriptor. It is checked before reading the descriptor, which is
            // otherwise read as a current one and may fail the schema validation
            if (!upgrade && readDeclaredSchemaVersion(reader, descriptorUrl) == null) {
                throw new NoAutomationPackageSchemaVersionSetException(STEP_YAML_SCHEMA_VERSION.toString());
            }
            AutomationPackageDescriptorYaml descriptor = reader.readAutomationPackageDescriptor(inputStream, descriptorUrl.toString(), archive.getOriginalFileName());
            boolean noVersionDeclared = descriptor.getVersion().getValue() == null;

            try {
                Path descriptorPath = Path.of(descriptorUrl.toURI());
                descriptor.setFragmentPath(descriptorPath);
                AutomationPackageContent content = newContentInstance();
                // Keeps the order the fragments are read in, which decides the fragment reported as outdated
                Set<AutomationPackageFragmentYaml> fragments = new LinkedHashSet<>();
                List<Plan> plainTextPlans = new ArrayList<>();
                fillAutomationPackageWithImportedFragments(content, descriptor, archive, fragments, plainTextPlans, null);
                AutomationPackage automationPackage = new AutomationPackage();
                automationPackage.setStatus(AutomationPackageStatus.EDITING);
                StagingAutomationPackageContext stagingContext = new StagingAutomationPackageContext(new AutomationPackageLocalResourceMapper(), automationPackage, AutomationPackageOperationMode.LOCAL, resourceManager, archive, content, null, null, new HashMap<>());
                AutomationPackageYamlFragmentManager fragmentManager = new AutomationPackageYamlFragmentManager(archive.getResourcePathMatchingResolver(), descriptor, fragments, getOrCreateDescriptorReader(), stagingContext, plainTextPlans);

                // The descriptor and each fragment may declare their own version, if any use a legacy version, upgrade is required
                List<AutomationPackageFragmentYaml> outdatedFragments = fragmentManager.getOutdatedFragments();
                if (!upgrade) {
                    if (!outdatedFragments.isEmpty()) {
                        throw legacySchemaVersionException(descriptor, outdatedFragments);
                    }
                } else if (noVersionDeclared || !outdatedFragments.isEmpty()) {
                    fragmentManager.upgradeToCurrentSchemaVersion();
                }
                // Transform resource references to AP resources as during AP deployment. Only required for plans  as
                // keywords plugins map their own resource references while the fragments are read;
                AutomationPackagePlansAttributesApplier.applySpecialAttributesToPlans(stagingContext,
                    fragmentManager.getBusinessObjects(Plan.class));
                return fragmentManager;
            } catch (FileSystemNotFoundException | URISyntaxException e) {
                throw new AutomationPackageReadingException("Failed to read automation package for editing. The most likely cause is that you were trying to load " +
                    "an automation package as a packaged jar. This is not supported and expected behaviour", e);
            }
        } catch (IOException e) {
            throw new AutomationPackageReadingException("Failed to read automation package for editing", e);
        }
    }

    /**
     * Reports the file declaring the legacy version: the descriptor itself or the first fragment found explicit setting a legacy version
     */
    private static LegacyAutomationPackageSchemaVersionSetException legacySchemaVersionException(AutomationPackageDescriptorYaml descriptor, List<AutomationPackageFragmentYaml> outdatedFragments) {
        AutomationPackageFragmentYaml declaring = outdatedFragments.stream()
            .filter(fragment -> fragment.getVersion().getValue() != null)
            .findFirst()
            .orElse(outdatedFragments.get(0));
        String currentVersion = STEP_YAML_SCHEMA_VERSION.toString();
        int outdatedFiles = outdatedFragments.size();
        if (declaring == descriptor) {
            return new LegacyAutomationPackageSchemaVersionSetException(declaring.getEffectiveVersion(), currentVersion, outdatedFiles);
        }
        Path fragmentPath = declaring.getFragmentPath();
        String fragment = fragmentPath == null ? ""
            : descriptor.getFragmentPath().getParent().relativize(fragmentPath).toString().replace('\\', '/');
        return new LegacyAutomationPackageSchemaVersionSetException(fragment, declaring.getEffectiveVersion(), currentVersion, outdatedFiles);
    }

    private static String readDeclaredSchemaVersion(AutomationPackageDescriptorReader reader, URL descriptorUrl) throws IOException {
        try (InputStream inputStream = AutomationPackageArchive.openStreamWithoutCaching(descriptorUrl)) {
            return reader.readDeclaredSchemaVersion(inputStream);
        }
    }

    private void fillAutomationPackageWithImportedFragments(AutomationPackageContent targetPackage, AutomationPackageFragmentYaml fragment, T archive, Set<AutomationPackageFragmentYaml> fragments) throws AutomationPackageReadingException {
        fillAutomationPackageWithImportedFragments(targetPackage, fragment, archive, fragments, new ArrayList<>(), null);
    }


    /**
     *
     * @param targetPackage    Target Automation package content to be filled by fragment read entities
     * @param fragment         Fragment to read
     * @param archive          Automation package archive
     * @param fragments        Set of all automation package fragments collected during  recursive reading of fragments.
     * @param plainTextPlans   List of the plans parsed from plain text collected during recursive reading of fragments.
     * @param inheritedVersion the schema version the fragment inherits from the descriptor or fragment importing it,
     *                         null for the descriptor. A fragment usually declares no version of its own, and the
     *                         fragments it imports then inherit this one. The version decides whether the migrations of
     *                         the automation package format apply to them
     * @throws AutomationPackageReadingException Thrown upon errors when reading the fragment
     */
    private void fillAutomationPackageWithImportedFragments(AutomationPackageContent targetPackage, AutomationPackageFragmentYaml fragment, T archive, Set<AutomationPackageFragmentYaml> fragments, List<Plan> plainTextPlans, String inheritedVersion) throws AutomationPackageReadingException {
        fillContentSections(targetPackage, fragment, archive);
        List<Plan> fragmentPlainTextPlans = readPlainTextPlans(fragment, archive);
        targetPackage.getPlans().addAll(fragmentPlainTextPlans);
        plainTextPlans.addAll(fragmentPlainTextPlans);

        String declaredVersion = fragment.getVersion().getValue();
        String packageVersion = declaredVersion != null ? declaredVersion : inheritedVersion;

        if (!fragment.getFragments().isEmpty()) {
            for (PatchableYamlPrimitive<String> importedFragmentReference : fragment.getFragments()) {
                List<URL> resources;
                try {
                    resources = archive.getResourcesByPattern(importedFragmentReference.toString());
                } catch (IllegalArgumentException e) {
                    throw new AutomationPackageReadingException("Invalid fragment reference '" + importedFragmentReference + "' in the automation package: " + e.getMessage(), e);
                }
                for (URL resource : resources) {
                    try (InputStream fragmentYamlStream = AutomationPackageArchive.openStreamWithoutCaching(resource)) {
                        AutomationPackageFragmentYaml referencedFragment = getOrCreateDescriptorReader().readAutomationPackageFragment(fragmentYamlStream, resource.toString(), archive.getAutomationPackageName(), packageVersion);
                        fragments.add(referencedFragment);
                        try {
                            referencedFragment.setFragmentPath(Path.of(resource.toURI()));
                        } catch (FileSystemNotFoundException e) {
                            logger.warn("Could not set Fragment path for fragment editing while loading fragment. " +
                                "This is likely due to loading the automation package as a jar and not as a file system folder. This is expected behaviour");
                        }

                        fillAutomationPackageWithImportedFragments(targetPackage, referencedFragment, archive, fragments, plainTextPlans, packageVersion);
                    } catch (IOException | URISyntaxException e) {
                        throw new AutomationPackageReadingException("Unable to read fragment in automation package: " + importedFragmentReference, e);
                    }
                }
            }
        }
    }

    protected void fillContentSections(AutomationPackageContent targetPackage, AutomationPackageFragmentYaml fragment, T archive) throws AutomationPackageReadingException {
        targetPackage.getKeywords().addAll(fragment.getKeywords());
        targetPackage.getPlans().addAll(fragment.getPlans().stream().map(p -> getOrCreateDescriptorReader().getPlanReader().yamlPlanToPlan(p)).collect(Collectors.toList()));

        for (Map.Entry<String, PatchableYamlList<?>> additionalField : fragment.getAdditionalFields().entrySet()) {
            boolean hooked = hookRegistry.onAdditionalDataRead(additionalField.getKey(), additionalField.getValue(), targetPackage);
            if (!hooked) {
                logger.warn("Hook not found for additional field " + additionalField.getKey() + ". The additional field has been skipped");
            }
        }
    }

    private List<Plan> readPlainTextPlans(AutomationPackageFragmentYaml fragment, T archive) throws AutomationPackageReadingException {
        List<Plan> plans = new ArrayList<>();
        // parse plain - text plans
        for (YamlPlainTextPlan plainTextPlan : fragment.getPlansPlainText()) {
            // the schema does not require the file, and is not enforced by default
            if (plainTextPlan == null || plainTextPlan.getFile() == null || plainTextPlan.getFile().isBlank()) {
                String planName = plainTextPlan == null ? null : plainTextPlan.getName();
                throw new AutomationPackageReadingException("Invalid plain text plan" +
                    (planName == null ? "" : " '" + planName + "'") +
                    " in the automation package: the 'file' property is missing. It must reference a plain text plan file, or a pattern such as 'plans/*.plan', " +
                    "relative to the root of the automation package.");
            }
            String invalidPlainTextPlanReference = "Invalid plain text plan reference '" + plainTextPlan.getFile() + "' in the automation package: ";
            try {
                List<URL> urls;
                boolean wildcard = false;
                if (ResourcePathMatchingResolver.containsWildcard(plainTextPlan.getFile())) {
                    wildcard = true;
                    ResourcePathMatchingResolver resourceResolver = archive.getResourcePathMatchingResolver();
                    try {
                        urls = resourceResolver.getResourcesByPattern(plainTextPlan.getFile());
                    } catch (IllegalArgumentException e) {
                        throw new AutomationPackageReadingException(invalidPlainTextPlanReference + e.getMessage(), e);
                    }
                } else {
                    URL url = archive.getResource(plainTextPlan.getFile());
                    if (url == null) {
                        throw new AutomationPackageReadingException(invalidPlainTextPlanReference + "The file '" + plainTextPlan.getFile() + "' could not be found in the automation package. " + ResourcePathMatchingResolver.PATH_HINT);
                    }
                    urls = List.of(url);
                }

                if (urls.isEmpty()) {
                    throw new AutomationPackageReadingException("No plain text plans have been found for the following path: " + plainTextPlan.getFile());
                }

                for (URL url : urls) {
                    try (InputStream is = AutomationPackageArchive.openStreamWithoutCaching(url)) {
                        Plan parsedPlan = planTextPlanParser.parse(is, plainTextPlan.getRootType() == null ? RootArtefactType.TestCase : plainTextPlan.getRootType());
                        String planNameInYaml = plainTextPlan.getName();
                        String finalPlanName;
                        if (!wildcard) {
                            finalPlanName = (planNameInYaml == null || planNameInYaml.isEmpty()) ? plainTextPlan.getFile() : planNameInYaml;
                        } else {
                            if (planNameInYaml != null && !planNameInYaml.isEmpty()) {
                                throw new AutomationPackageReadingException("planName is not supported in combination with wildcards");
                            }
                            String urlFile = url.getFile();
                            if (urlFile != null && !urlFile.isEmpty()) {
                                int fileNameBeginIndex = urlFile.lastIndexOf(ResourcePathMatchingResolver.getCanonicalPathSeparator());
                                if (fileNameBeginIndex > 0) {
                                    finalPlanName = urlFile.substring(fileNameBeginIndex + 1);
                                } else {
                                    finalPlanName = url.getPath();
                                }
                            } else {
                                finalPlanName = url.getPath();
                            }
                        }
                        YamlPlanReader.setPlanName(parsedPlan, finalPlanName);
                        parsedPlan.setCategories(plainTextPlan.getCategories());
                        YamlMetadata.applyTo(parsedPlan, plainTextPlan.getMetadata());
                        plans.add(parsedPlan);
                    } catch (IOException ex) {
                        throw new AutomationPackageReadingException("Unable to read plain text plan from url: " + url.getFile(), ex);
                    }
                }

            } catch (StepsParser.ParsingException e) {
                throw new AutomationPackageReadingException("Unable to read plain text plan: " + plainTextPlan.getFile(), e);
            }
        }
        return plans;
    }

    protected synchronized AutomationPackageDescriptorReader getOrCreateDescriptorReader() {
        // lazy initialization of descriptor reader (performance issue)
        if (descriptorReader == null) {
            this.descriptorReader = new AutomationPackageDescriptorReader(jsonSchemaPath, serializationRegistry);
        }
        return descriptorReader;
    }

    public synchronized void updateJsonSchema(String jsonSchemaPath) {
        logger.info("Change json schema for automation package to {}", jsonSchemaPath);
        this.jsonSchemaPath = jsonSchemaPath;
        this.descriptorReader = null;
    }

    private enum FilterResult {
        NOT_FILTERED,
        FILTERED_BY_INCLUDED,
        FILTERED_BY_EXCLUDED
    }

    public String getDescriptorJsonSchema() {
        return getOrCreateDescriptorReader().getJsonSchema();
    }
}
