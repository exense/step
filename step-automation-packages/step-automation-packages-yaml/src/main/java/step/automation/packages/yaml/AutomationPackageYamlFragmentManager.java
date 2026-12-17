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
package step.automation.packages.yaml;

import org.apache.commons.io.FileUtils;
import step.automation.packages.ApFileNames;
import step.automation.packages.ResourcePathMatchingResolver;
import step.automation.packages.StagingAutomationPackageContext;
import step.automation.packages.mappers.interfaces.BusinessObjectToYamlMapper;
import step.automation.packages.mappers.interfaces.BusinessObjectToYamlMapping;
import step.automation.packages.mappers.interfaces.YamlToBusinessObjectMapper;
import step.automation.packages.mappers.interfaces.YamlToBusinessObjectMapping;
import step.automation.packages.yaml.model.AutomationPackageDescriptorYaml;
import step.automation.packages.yaml.model.AutomationPackageFragmentYaml;
import step.automation.packages.yaml.model.AutomationPackageFragmentYamlImpl;
import step.automation.packages.yaml.model.YamlAutomationPackageDependency;
import step.core.Version;
import step.core.accessors.AbstractOrganizableObject;
import step.core.plans.Plan;
import step.core.scanner.CachedAnnotationScanner;
import step.core.yaml.NamedPatchableYamlModel;
import step.core.yaml.PatchableYamlModel;
import step.core.yaml.PatchingContext;
import step.core.yaml.deserialization.AutomationPackageConcurrentEditException;
import step.core.yaml.deserialization.AutomationPackagePerObjectSaveUnsupportedException;
import step.core.yaml.deserialization.AutomationPackageUpdateException;
import step.core.yaml.deserialization.PatchableYamlList;
import step.core.yaml.deserialization.PatchableYamlPrimitive;
import step.plans.parser.yaml.YamlPlanReader;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class AutomationPackageYamlFragmentManager {

    protected final Path apRoot;
    private final ResourcePathMatchingResolver resourcePathMatchingResolver;

    public enum NewObjectFragmentMode {
        /**
         * Write new objects into fragment with fixed path. PATH indicates fragment yaml. Default: default is [ap field name].yml
         */
        FRAGMENT,
        /**
         * Write new objects into new fragment, fragment name is given by object name. PATH indicates subfolder of fragment, default is [ap field name].
         */
        PER_OBJECT,
    }

    public static final String PROPERTY_NEW_OBJECT_FRAGMENT_MODE = "newFragmentPaths.%s.mode";
    public static final String PROPERTY_NEW_OBJECT_FRAGMENT_PATH = "newFragmentPaths.%s.path";

    /**
     * Custom field set to true on the business objects that cannot be saved nor removed
     */
    public static final String CUSTOM_FIELD_READ_ONLY = "readOnly";
    /**
     * Custom field telling the user why a business object is read-only
     */
    public static final String CUSTOM_FIELD_READ_ONLY_REASON = "readOnlyReason";
    public static final String PLAIN_TEXT_PLAN_READ_ONLY_REASON = "This plan is defined in its own file using the plain text plan syntax and cannot be edited in the Studio. To change it, edit the file directly.";

    // TODO: These maps could potentially be combined, but this is a non-trivial task.
    protected final Map<AbstractOrganizableObject, PatchableYamlModel> patchableMap = new ConcurrentHashMap<>();
    protected final Map<AbstractOrganizableObject, AutomationPackageFragmentYaml> fragmentMap = new ConcurrentHashMap<>();
    // The business objects of the package that are not defined as YAML entities, the plain text plans for instance
    private final Set<AbstractOrganizableObject> readOnlyBusinessObjects = ConcurrentHashMap.newKeySet();

    protected Properties properties = new Properties();
    public final AutomationPackageFragmentYaml descriptorYaml;
    private final List<AutomationPackageFragmentYaml> importedFragments;

    private final Map<Class<?>, BusinessObjectToYamlMapper<?, ?>> businessObjectToYamlMappers;

    public AutomationPackageYamlFragmentManager(ResourcePathMatchingResolver resourcePathMatchingResolver, AutomationPackageDescriptorYaml descriptorYaml, Set<AutomationPackageFragmentYaml> fragments, AutomationPackageDescriptorReader descriptorReader, StagingAutomationPackageContext stagingContext) {
        this(resourcePathMatchingResolver, descriptorYaml, fragments, descriptorReader, stagingContext, List.of());
    }

    /**
     * @param plainTextPlans the plans of the package parsed from plain text. They are returned as the other plans,
     *                       but are read-only: they can neither be saved nor removed
     */
    public AutomationPackageYamlFragmentManager(ResourcePathMatchingResolver resourcePathMatchingResolver, AutomationPackageDescriptorYaml descriptorYaml, Set<AutomationPackageFragmentYaml> fragments, AutomationPackageDescriptorReader descriptorReader, StagingAutomationPackageContext stagingContext,
                                                List<Plan> plainTextPlans) {
        Objects.requireNonNull(plainTextPlans, "plainTextPlans must not be null");
        this.resourcePathMatchingResolver = resourcePathMatchingResolver;
        this.descriptorYaml = descriptorYaml;

        // Registered first: the mappers referring to other entities, the schedules for instance, find them
        plainTextPlans.forEach(plan -> registerReadOnlyBusinessObject(plan, PLAIN_TEXT_PLAN_READ_ONLY_REASON));

        apRoot = descriptorYaml.getFragmentPath().getParent();

        Map<Class<?>, Object> injectables = new HashMap<>();

        injectables.put(YamlPlanReader.class, descriptorReader.getPlanReader());
        injectables.put(StagingAutomationPackageContext.class, stagingContext);
        injectables.put(AutomationPackageYamlFragmentManager.class, this);

        businessObjectToYamlMappers = createBusinessObjectToYamlMappers(injectables);
        Collection<YamlToBusinessObjectMapper<?, ?>> yamlToBusinessObjectMappers = createYamlToBusinessObjectMappers(injectables);

        importedFragments = fragments.stream()
            .filter(f -> f != descriptorYaml)
            .collect(Collectors.toList());

        // The mappers referring to other entities come last, each mapper being applied to the whole package
        yamlToBusinessObjectMappers.stream()
            .sorted(Comparator.comparing(YamlToBusinessObjectMapper::dependsOnOtherEntities))
            .forEach(mapper -> {
                descriptorYaml.initializeMaps(mapper, patchableMap, fragmentMap);
                importedFragments.forEach(f -> f.initializeMaps(mapper, patchableMap, fragmentMap));
            });
    }

    private void registerReadOnlyBusinessObject(AbstractOrganizableObject businessObject, String reason) {
        Objects.requireNonNull(businessObject, "read-only business object must not be null");
        businessObject.addCustomField(CUSTOM_FIELD_READ_ONLY, true);
        businessObject.addCustomField(CUSTOM_FIELD_READ_ONLY_REASON, reason);
        readOnlyBusinessObjects.add(businessObject);
    }

    private Map<Class<?>, BusinessObjectToYamlMapper<?, ?>> createBusinessObjectToYamlMappers(Map<Class<?>, Object> injectables) {
        var mappers = new HashMap<Class<?>, BusinessObjectToYamlMapper<?, ?>>();

        for (Class<?> annotatedClass : CachedAnnotationScanner.getClassesWithAnnotation(BusinessObjectToYamlMapping.class)) {
            BusinessObjectToYamlMapping annotation = annotatedClass.getAnnotation(BusinessObjectToYamlMapping.class);
            mappers.put(annotation.sourceClass(), instantiateWithInjectables(BusinessObjectToYamlMapping.class, annotatedClass, injectables));
        }

        return mappers;
    }

    private Collection<YamlToBusinessObjectMapper<?, ?>> createYamlToBusinessObjectMappers(Map<Class<?>, Object> injectables) {
        List<YamlToBusinessObjectMapper<?, ?>> list = new ArrayList<>();

        for (Class<?> annotatedClass : CachedAnnotationScanner.getClassesWithAnnotation(YamlToBusinessObjectMapping.class)) {
            list.add(instantiateWithInjectables(YamlToBusinessObjectMapping.class, annotatedClass, injectables));
        }

        return list;
    }

    // Instantiates a class found by scanning annotations; The class must have exactly one constructor
    // whose arguments can be found in the injectables map.
    @SuppressWarnings("unchecked")
    private <T> T instantiateWithInjectables(Class<?> annotationType, Class<?> annotatedClass, Map<Class<?>, Object> injectables) {
        var constructors = annotatedClass.getConstructors();
        if (constructors.length != 1) {
            throw new IllegalStateException("Expected exactly one constructor for @" + annotationType.getSimpleName() + "-annotated class "
                + annotatedClass.getName() + ", but found " + constructors.length);
        }

        var constructor = constructors[0];
        try {
            var parameters = Arrays.stream(constructor.getParameterTypes())
                .map(injectables::get)
                .toArray();

            return (T) constructor.newInstance(parameters);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public void setProperties(Properties properties) {
        this.properties = properties;
    }

    @SuppressWarnings("unchecked")
    public <BO extends AbstractOrganizableObject, T> Iterable<BO> getBusinessObjects(Class<T> boClass) {
        return Stream.concat(patchableMap.keySet().stream(), readOnlyBusinessObjects.stream())
            .filter(businessObject -> boClass.isAssignableFrom(businessObject.getClass()))
            .map(businessObject -> (BO) businessObject).collect(Collectors.toList());
    }

    /**
     * @return true if the business object can neither be saved nor removed, as flagged by its custom field
     * {@value #CUSTOM_FIELD_READ_ONLY}
     */
    public static boolean isReadOnly(AbstractOrganizableObject object) {
        Objects.requireNonNull(object, "object must not be null");
        return Boolean.TRUE.equals(object.getCustomField(CUSTOM_FIELD_READ_ONLY));
    }

    /**
     * @throws AutomationPackageReadOnlyEntityException if the business object is read-only
     */
    public static void requireEditable(AbstractOrganizableObject object) {
        if (isReadOnly(object)) {
            String message = String.format("'%s' is read-only", object.getAttribute(AbstractOrganizableObject.NAME));
            Object reason = object.getCustomField(CUSTOM_FIELD_READ_ONLY_REASON);
            throw new AutomationPackageReadOnlyEntityException(reason == null ? message : message + ": " + reason);
        }
    }

    @SuppressWarnings("unchecked")
    public synchronized <BO extends AbstractOrganizableObject, YO extends PatchableYamlModel> BO save(BO object) {
        requireEditable(object);

        BusinessObjectToYamlMapper<BO, YO> mapper = (BusinessObjectToYamlMapper<BO, YO>) businessObjectToYamlMappers.get(object.getClass());
        if (mapper == null) {
            throw new AutomationPackageUpdateException("No BusinessObjectToYamlMapper registered for class: " + object.getClass().getName());
        }
        YO newYamlObject = mapper.toYamlObject(object);

        AutomationPackageFragmentYaml fragment = fragmentMap.get(object);

        if (fragment == null) {
            fragment = fragmentForNewObject(newYamlObject, mapper.getCollectionName());
            fragmentMap.put(object, fragment);
            newYamlObject.setPatchingContext(fragment.getPatchingContext());
            addFragmentEntity(fragment, fragment.getListForYamlObject(mapper.getCollectionName()), newYamlObject);
        } else {
            YO oldYamlObject = (YO) patchableMap.get(object);
            modifyFragmentEntity(fragment, fragment.getListForYamlObject(mapper.getCollectionName()), oldYamlObject, newYamlObject, mapper.getCollectionName());
        }
        patchableMap.put(object, newYamlObject);

        return object;
    }

    @SuppressWarnings("unchecked")
    public synchronized <BO extends AbstractOrganizableObject> void remove(BO object) {
        requireEditable(object);
        BusinessObjectToYamlMapper<BO, ?> mapper = (BusinessObjectToYamlMapper<BO, ?>) businessObjectToYamlMappers.get(object.getClass());
        if (mapper == null) {
            throw new AutomationPackageUpdateException("No BusinessObjectToYamlMapper registered for class: " + object.getClass().getName());
        }
        AutomationPackageFragmentYaml fragment = fragmentMap.get(object);
        removeFragmentEntity(fragment, fragment.getListForYamlObject(mapper.getCollectionName()), object);
    }

    /**
     * @return the dependencies declared by the descriptor, in declaration order. Empty if it declares none
     */
    public synchronized List<YamlAutomationPackageDependency> getDependencies() {
        return List.copyOf(descriptor().getDependencies());
    }

    /**
     * Adds a dependency after the ones declared by the descriptor, and writes the descriptor.
     *
     * @param libraryReference the library, {@code null} or blank for none
     * @param project          the target project, {@code null} or blank for the project of the automation package
     * @throws IllegalArgumentException if a source is invalid, see {@link YamlAutomationPackageDependency#toDeclaration()}
     */
    public synchronized void addDependency(String packageReference, String libraryReference, String project) {
        descriptor().getDependencies().add(newDependency(packageReference, libraryReference, project));
        descriptorYaml.writeToDisk();
    }

    /**
     * Replaces a dependency declared by the descriptor, and writes the descriptor.
     *
     * @param index the position of the dependency, see {@link #getDependencies()}
     * @throws IllegalArgumentException if the index or a source is invalid
     */
    public synchronized void replaceDependency(int index, String packageReference, String libraryReference, String project) {
        PatchableYamlList<YamlAutomationPackageDependency> dependencies = descriptor().getDependencies();
        YamlAutomationPackageDependency oldDependency = dependencyAt(dependencies, index);
        dependencies.replaceItem(oldDependency, newDependency(packageReference, libraryReference, project));
        descriptorYaml.writeToDisk();
    }

    /**
     * Removes a dependency declared by the descriptor, and writes the descriptor.
     *
     * @param index the position of the dependency, see {@link #getDependencies()}
     * @throws IllegalArgumentException if the index is invalid
     */
    public synchronized void removeDependency(int index) {
        PatchableYamlList<YamlAutomationPackageDependency> dependencies = descriptor().getDependencies();
        dependencies.remove(dependencyAt(dependencies, index));
        descriptorYaml.writeToDisk();
    }

    private AutomationPackageDescriptorYaml descriptor() {
        if (descriptorYaml instanceof AutomationPackageDescriptorYaml descriptor) {
            return descriptor;
        } else {
            throw new AutomationPackageUpdateException(descriptorYaml.getFragmentPath() + " is not the descriptor of an automation package");
        }
    }

    private static YamlAutomationPackageDependency dependencyAt(List<YamlAutomationPackageDependency> dependencies, int index) {
        if (index < 0 || index >= dependencies.size()) {
            throw new IllegalArgumentException("The automation package declares no dependency at position " + index);
        }
        return dependencies.get(index);
    }

    private YamlAutomationPackageDependency newDependency(String packageReference, String libraryReference, String project) {
        YamlAutomationPackageDependency dependency = new YamlAutomationPackageDependency(descriptorYaml.getPatchingContext());
        dependency.setPackageReference(toReference(packageReference));
        dependency.setLibraryReference(toReference(libraryReference));
        dependency.setProject(trimToNull(project));
        // Checks the sources before anything is written
        dependency.toDeclaration();
        return dependency;
    }

    /**
     * Returns the trimmed reference with Unix line endings, {@code null} if it is blank. A Maven snippet pasted on
     * Windows has Windows line endings. They make no difference to the XML, but a YAML block cannot hold them, so the
     * snippet would be written as a quoted string.
     */
    private static String toReference(String value) {
        String reference = trimToNull(value);
        return reference == null ? null : reference.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String trimToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private <T extends PatchableYamlModel> void addFragmentEntity(AutomationPackageFragmentYaml fragment, PatchableYamlList<T> entityList, T newEntity) {
        entityList.add(newEntity);
        fragment.writeToDisk();
    }

    private <T extends PatchableYamlModel> void modifyFragmentEntity(AutomationPackageFragmentYaml fragment, PatchableYamlList<T> entityList, T oldEntity, T newEntity, String fieldName) {
        entityList.replaceItem(oldEntity, newEntity);


        if (oldEntity instanceof NamedPatchableYamlModel namedOldEntity && newEntity instanceof NamedPatchableYamlModel namedNewEntity) {

            // Names did not change - skip entire move logic
            if (!Objects.equals(namedNewEntity.getName(), namedOldEntity.getName())) {

                Path oldRelativePath = determineRelativePathFor(oldEntity, fieldName);
                Path newRelativePath = determineRelativePathFor(newEntity, fieldName);

                // Path did not change - skip entire move logic
                if (!oldRelativePath.equals(newRelativePath)) {
                    Path oldAbsolutePath = apRoot.resolve(oldRelativePath);

                     /*  oldRelativePath is the path which would have been given to old version of the entity
                         by the fragment manager. If it matches the fragment path, this means that
                         the fragment path was intended to follow the naming convention based on the configuration
                         (i.e. PER_OBJECT naming)

                         if the paths don't match, then simply skip the renaming. This silently allows for:
                          - legacy fragments which don't follow the naming convention
                          - FRAGMENT type naming (fixed fragment for object types such as Parameters)
                      */
                    if (oldAbsolutePath.equals(fragment.getFragmentPath())) {
                        Path newAbsolutePath = apRoot.resolve(newRelativePath);

                        try {
                            FileUtils.moveFile(oldAbsolutePath.toFile(), newAbsolutePath.toFile());
                            fragment.setFragmentPath(newAbsolutePath);
                        } catch (IOException e) {
                            throw new AutomationPackageConcurrentEditException(
                                String.format("Unable to rename file %s to file %s. Was the file renamed or deleted outside the editor?", oldAbsolutePath, newAbsolutePath));
                        }

                        AutomationPackageFragmentYaml referencingFragment = determineReferencingFragment(oldRelativePath)
                            .orElse(descriptorYaml);

                        String newReference = determineFragmentReferenceString(newEntity, fieldName, true);
                        String oldReference = resourcePathMatchingResolver.getFragmentReferenceString(oldRelativePath);

                        // If the old reference is explicitly present in the YAML list, replace it with the new one.
                        if (referencingFragment.getFragments().removeIf(f -> f.getValue().equals(oldReference))) {
                            referencingFragment.getFragments().add(new PatchableYamlPrimitive<>(referencingFragment.getPatchingContext(), newReference));
                            referencingFragment.writeToDisk();
                        }
                    }
                }
            }
        }

        fragment.writeToDisk();
    }

    private <BO extends AbstractOrganizableObject, T extends PatchableYamlModel> void removeFragmentEntity(AutomationPackageFragmentYaml fragment, PatchableYamlList<T> entityList, BO object) {

        PatchableYamlModel yamlObject = patchableMap.get(object);
        entityList.remove(yamlObject);

        patchableMap.remove(object);
        fragmentMap.remove(object);

        if (fragment.isEmpty()) {
            try {
                FileUtils.delete(fragment.getFragmentPath().toFile());

                determineReferencingFragment(fragment.getFragmentPath()).ifPresent(referencingFragment -> {
                    String relativeFragmentReference = resourcePathMatchingResolver
                        .getFragmentReferenceString(apRoot.relativize(fragment.getFragmentPath()));
                    if (referencingFragment.getFragments().removeIf(f -> f.getValue().equals(relativeFragmentReference))) {
                        referencingFragment.writeToDisk();
                    }
                });
            } catch (IOException e) {
                throw new AutomationPackageConcurrentEditException(String.format("%s was removed outside the editor", fragment.getFragmentPath()));
            }
        } else {
            fragment.writeToDisk();
        }
    }

    private AutomationPackageFragmentYaml fragmentForNewObject(PatchableYamlModel patchable, String fieldName) {

        Path path = determineRelativePathFor(patchable, fieldName);
        Path absolutePath = apRoot.resolve(path);

        Optional<AutomationPackageFragmentYaml> optionalExistingFragment = fragmentMap
            .values().stream().filter(f -> f.getFragmentPath().equals(absolutePath)).findAny();
        if (optionalExistingFragment.isPresent()) {
            return optionalExistingFragment.get();
        }

        PatchingContext context = new PatchingContext(absolutePath.toString(), "---", descriptorYaml.getPatchingContext().getMapper());
        AutomationPackageFragmentYaml fragment = new AutomationPackageFragmentYamlImpl(context);
        fragment.setFragmentPath(absolutePath);

        // if the fragment isn't referenced yet in the YAML list, add it
        if (determineReferencingFragment(path).isEmpty()) {
            String referencingPath = determineFragmentReferenceString(patchable, fieldName, true);
            descriptorYaml.getFragments().add(new PatchableYamlPrimitive<>(descriptorYaml.getPatchingContext(), referencingPath));
            descriptorYaml.writeToDisk();
        }
        return fragment;
    }

    private Optional<AutomationPackageFragmentYaml> determineReferencingFragment(Path path) {
        return Stream.concat(Stream.of(descriptorYaml), new LinkedHashSet<>(fragmentMap.values()).stream())
            .filter(fragment -> fragment.getFragments().stream()
                .anyMatch(pattern -> resourcePathMatchingResolver.isMatchingPath(pattern.getValue(), path)))
            .findFirst();
    }

    /**
     * Determines the concrete filesystem path (i.e. filename), relative to the AP root, where a given
     * PatchableYamlModel is/should be located. The result may vary on the {@link NewObjectFragmentMode}
     * setting (e.g. data could go into a single aggregated YAML file, or a file per entity).
     * <p>
     * For the fragment-list <i>reference</i> string (which may be a per-object wildcard) see
     * {@link #determineFragmentReferenceString(PatchableYamlModel, String, boolean)}.
     *
     * @param patchable  existing model instance
     * @param entityName YAML entity name containing this model's instances (e.g. "plans", "keywords")
     * @return path to the file location for the given patchable.
     */
    private Path determineRelativePathFor(PatchableYamlModel patchable, String entityName) {
        FragmentLocation location = resolveFragmentLocation(entityName);
        return switch (location.mode()) {
            case NewObjectFragmentMode.FRAGMENT -> new File(location.relativeFragmentPath()).toPath();
            case NewObjectFragmentMode.PER_OBJECT -> {
                if (patchable instanceof NamedPatchableYamlModel namedPatchableYamlModel) {
                    // the extension is appended after the sanitising, which caps the length of the name
                    yield new File(location.relativeFragmentPath()).toPath()
                        .resolve(ApFileNames.sanitize(namedPatchableYamlModel.getName()) + ".yml");
                }
                throw perObjectSaveUnsupported(entityName);
            }
        };
    }

    /**
     * Determines the reference string for the YAML fragment list.
     * <ul>
     *     <li>{@code useWildcard == false}: the concrete path of this object's fragment
     *     (e.g. {@code plans/My Plan.yml}), reusing {@link #determineRelativePathFor}.</li>
     *     <li>{@code useWildcard == true} (PER_OBJECT mode): a per-object glob such as
     *     {@code plans/*.yml}.</li>
     * </ul>
     * The wildcard case is built as a string rather than through a {@link Path}, because a wildcard
     * filename is not representable as a Path on all platforms ('*' is an illegal character in a
     * Windows path). The concrete case still goes through a Path.
     */
    private String determineFragmentReferenceString(PatchableYamlModel patchable, String entityName, boolean useWildcard) {
        if (!useWildcard) {
            return resourcePathMatchingResolver.getFragmentReferenceString(determineRelativePathFor(patchable, entityName));
        }
        FragmentLocation location = resolveFragmentLocation(entityName);
        String base = resourcePathMatchingResolver.getFragmentReferenceString(new File(location.relativeFragmentPath()).toPath());
        return switch (location.mode()) {
            case NewObjectFragmentMode.FRAGMENT -> base;
            case NewObjectFragmentMode.PER_OBJECT -> {
                if (patchable instanceof NamedPatchableYamlModel) {
                    yield base + ResourcePathMatchingResolver.getCanonicalPathSeparator() + "*.yml";
                }
                throw perObjectSaveUnsupported(entityName);
            }
        };
    }

    private FragmentLocation resolveFragmentLocation(String entityName) {
        NewObjectFragmentMode mode = NewObjectFragmentMode.valueOf(properties.getProperty(String.format(PROPERTY_NEW_OBJECT_FRAGMENT_MODE, entityName), NewObjectFragmentMode.PER_OBJECT.name()));
        String defaultRelativeFragmentPath = (mode == NewObjectFragmentMode.FRAGMENT) ? entityName + ".yml" : entityName;
        String relativeFragmentPath = properties.getProperty(String.format(PROPERTY_NEW_OBJECT_FRAGMENT_PATH, entityName), defaultRelativeFragmentPath);
        return new FragmentLocation(mode, relativeFragmentPath);
    }

    private AutomationPackagePerObjectSaveUnsupportedException perObjectSaveUnsupported(String entityName) {
        return new AutomationPackagePerObjectSaveUnsupportedException(String.format("""
            Saving by object name is unsupported for %1$s, please configure the entity to be stored in a specified single fragment, i.e.

            %2$s = %1$s.yml
            %3$s = %4$s
            """, entityName, String.format(PROPERTY_NEW_OBJECT_FRAGMENT_PATH, entityName), String.format(PROPERTY_NEW_OBJECT_FRAGMENT_MODE, entityName), NewObjectFragmentMode.FRAGMENT.name()));
    }

    private record FragmentLocation(NewObjectFragmentMode mode, String relativeFragmentPath) {
    }

    /**
     * @return the descriptor and the fragments read against an older schema version, and therefore migrated while read,
     * the descriptor first
     */
    public List<AutomationPackageFragmentYaml> getOutdatedFragments() {
        return Stream.concat(Stream.of(descriptorYaml), importedFragments.stream())
            .filter(AutomationPackageYamlFragmentManager::isOutdated)
            .collect(Collectors.toList());
    }

    private static boolean isOutdated(AutomationPackageFragmentYaml fragment) {
        String effectiveVersion = fragment.getEffectiveVersion();
        return effectiveVersion != null && new Version(effectiveVersion).compareTo(YamlAutomationPackageVersions.ACTUAL_VERSION) < 0;
    }

    /**
     * Rewrites against the current schema the files read from an older schema version, or declaring none. These files
     * were migrated while read: their entities are saved again, which writes the syntax they were migrated to, and the
     * ones declaring their own version then declare the current one, so that they are not migrated a second time when
     * read again. Each of them is written, including the ones holding no supported entity: the content the editor does
     * not support is written as it was migrated. The files already current are left untouched.
     * <p>
     * The descriptor is written last: should the upgrade fail before, it still declares its former version and is
     * migrated again when read, instead of passing the fragments not written yet for current ones
     */
    public synchronized void upgradeToCurrentSchemaVersion() {
        String currentVersion = YamlAutomationPackageVersions.ACTUAL_VERSION.toString();
        List<AutomationPackageFragmentYaml> outdatedFragments = getOutdatedFragments();

        List<AbstractOrganizableObject> outdatedEntities = fragmentMap.entrySet().stream()
            .filter(e -> outdatedFragments.contains(e.getValue()))
            .map(Map.Entry::getKey)
            .collect(Collectors.toList());
        outdatedEntities.forEach(this::save);

        for (AutomationPackageFragmentYaml fragment : importedFragments) {
            if (outdatedFragments.contains(fragment)) {
                if (fragment.getVersion().getValue() != null) {
                    fragment.setVersionString(currentVersion);
                }
                fragment.writeToDisk();
            }
        }
        if (outdatedFragments.contains(descriptorYaml) || descriptorYaml.getVersion().getValue() == null) {
            descriptorYaml.setVersionString(currentVersion);
            descriptorYaml.writeToDisk();
        }
    }
}
