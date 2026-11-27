package step.core.collections;

import ch.exense.commons.app.Configuration;
import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.Mockito;
import step.automation.packages.AutomationPackageHookRegistry;
import step.automation.packages.AutomationPackageReadingException;
import step.automation.packages.JavaAutomationPackageReader;
import step.automation.packages.deserialization.AutomationPackageSerializationRegistry;
import step.automation.packages.yaml.YamlAutomationPackageVersions;
import step.parameter.ParameterManager;
import step.parameter.automation.AutomationPackageParametersRegistration;
import step.resources.LocalResourceManagerImpl;

import java.io.File;
import java.util.Locale;

public class AutomationPackageWithInvalidFragmentWildcardTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();


    public AutomationPackageWithInvalidFragmentWildcardTest() {
        // networknt error messages are localized. Fix it to English for consistent assertions across developer machines
        Locale.setDefault(Locale.ENGLISH);
    }

    @Test
    public void testLoading() throws Exception {
        AutomationPackageSerializationRegistry serializationRegistry = new AutomationPackageSerializationRegistry();
        AutomationPackageHookRegistry hookRegistry = new AutomationPackageHookRegistry();
        AutomationPackageParametersRegistration.registerParametersHooks(hookRegistry, serializationRegistry, Mockito.mock(ParameterManager.class));
        var reader = new JavaAutomationPackageReader(YamlAutomationPackageVersions.ACTUAL_JSON_SCHEMA_PATH, hookRegistry, serializationRegistry, new Configuration());
        try {
            reader.getAutomationPackageYamlFragmentManager(new File("src/test/resources/testdata/ap-invalid-fragment-in-subfolder"), new LocalResourceManagerImpl(tempFolder.getRoot()), false);
            Assert.fail("Expected exception");
        } catch (AutomationPackageReadingException e) {
            Assert.assertEquals("""
                Unable to read the automation package yaml. Caused by: YAML Plan Validation Errors occurred in apResource:plans/invalid plan.yml:
                Line 6, Column 13: must be valid to one and only one schema, but 0 are valid
                Line 6, Column 13: property 'wrongArtefact' is not defined in the schema and the schema does not allow additional properties
                Line 4, Column 7: must be valid to one and only one schema, but 0 are valid
                Line 4, Column 7: property 'testCase' is not defined in the schema and the schema does not allow additional properties""", e.getMessage());
        }
    }
}
