package step.core.plans;

import ch.exense.commons.app.Configuration;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.MediaType;
import org.bson.types.ObjectId;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
import step.artefacts.Echo;
import step.artefacts.Sequence;
import step.attachments.AttachmentMeta;
import step.commons.activation.Expression;
import step.core.GlobalContext;
import step.core.access.User;
import step.core.accessors.AbstractIdentifiableObject;
import step.core.accessors.DefaultJacksonMapperProvider;
import step.core.accessors.InMemoryAccessor;
import step.core.controller.errorhandling.ErrorFilter;
import step.core.deployment.ControllerServiceException;
import step.core.dynamicbeans.DynamicValue;
import step.core.artefacts.reports.ReportNode;
import step.core.objectenricher.ObjectPredicate;
import step.framework.server.Session;
import step.parameter.Parameter;
import step.parameter.ParameterManager;
import step.parameter.ParameterScope;
import step.plugins.screentemplating.Input;
import step.plugins.screentemplating.ScreenInput;
import step.plugins.screentemplating.ScreenInputAccessor;
import step.plugins.screentemplating.ScreenTemplatePlugin;

import java.util.List;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import static step.core.plans.PlanVariableSuggestionsTest.*;

public class PlanVariableAutocompleteTest {
    @Test
    public void returnsMetadataFromCurrentPlanAndParametersWithoutEvaluatingOrExposingValues() throws Exception {
        GlobalContext context = new GlobalContext();
        context.setConfiguration(new Configuration());
        ScreenInput env = new ScreenInput(ScreenTemplatePlugin.EXECUTION_PARAMETERS, new Input("env"));
        env.getInput().setActivationExpression(new Expression("throw new AssertionError('must not run')"));
        ScreenInput otherProject = new ScreenInput(ScreenTemplatePlugin.EXECUTION_PARAMETERS, new Input("otherProject"));
        ScreenInputAccessor inputs = mock(ScreenInputAccessor.class);
        when(inputs.getScreenInputsByScreenId(ScreenTemplatePlugin.EXECUTION_PARAMETERS)).thenReturn(List.of(env, otherProject));
        context.put(ScreenInputAccessor.class, inputs);
        InMemoryAccessor<Parameter> parameters = new InMemoryAccessor<>();
        Parameter global = new Parameter(null, "host", "private-value-canary", "");
        Parameter computed = new Parameter(new Expression("throw new AssertionError('must not run')"), "computed", "", "");
        computed.setValue(new DynamicValue<>("throw new AssertionError('must not run')", "groovy"));
        Parameter secret = new Parameter(null, "secret", "secret-value-canary", "");
        secret.setProtectedValue(true);
        Parameter scoped = new Parameter(null, "keywordOnly", "value", "");
        scoped.setScope(ParameterScope.FUNCTION);
        Parameter foreign = new Parameter(null, "foreign", "other-project-value-canary", "");
        parameters.save(List.of(global, computed, secret, scoped, foreign));
        context.put(ParameterManager.class, new ParameterManager(parameters, null, context.getConfiguration(), null));

        Sequence root = new Sequence();
        Echo selected = new Echo();
        root.setChildren(List.of(variable("unsavedName"), selected));
        Plan plan = plan(root);
        Service service = new Service(context, object -> object != otherProject && object != foreign);
        PlanVariableAutocompleteRequest request = new PlanVariableAutocompleteRequest(plan.getId().toString(),
            selected.getId().toString(), "text", plan, List.of("customTarget", "env", "bad name"));
        ObjectMapper mapper = DefaultJacksonMapperProvider.getObjectMapper();
        request = mapper.readValue(mapper.writeValueAsString(request), PlanVariableAutocompleteRequest.class);
        List<PlanVariableSuggestion> result = service.getVariableSuggestions(request);
        List<String> names = result.stream().map(PlanVariableSuggestion::expression).toList();
        assertTrue(names.containsAll(List.of("env", "customTarget", "host", "computed", "unsavedName", "user")));
        assertFalse(names.contains("otherProject"));
        assertFalse(names.contains("foreign"));
        assertFalse(names.contains("secret"));
        assertFalse(names.contains("keywordOnly"));
        assertFalse(names.contains("executionParameters"));
        assertFalse(names.contains("bad name"));
        assertEquals(1, names.stream().filter("env"::equals).count());
        assertTrue(result.contains(new PlanVariableSuggestion("computed", "unknown")));
        assertFalse(mapper.writeValueAsString(result).contains("value-canary"));
        assertNotNull(service.checkedPlan);

        selected.getAttributes().put("name", "Echo name canary");
        List<PlanVariableSuggestion> properties = service.getVariableSuggestions(new PlanVariableAutocompleteRequest(
            plan.getId().toString(), selected.getId().toString(), "text", plan, null, "currentArtefact"));
        assertTrue(properties.contains(new PlanVariableSuggestion("currentArtefact.attributes", "object", true)));
        assertTrue(properties.contains(new PlanVariableSuggestion("currentArtefact.description", "string", false)));
        assertFalse(properties.stream().anyMatch(s -> s.expression().endsWith(".class") || s.expression().endsWith(".metaClass")));
        List<PlanVariableSuggestion> attributes = service.getVariableSuggestions(new PlanVariableAutocompleteRequest(
            plan.getId().toString(), selected.getId().toString(), "text", plan, null, "currentArtefact.attributes"));
        assertTrue(attributes.contains(new PlanVariableSuggestion("currentArtefact.attributes.name", "string", false)));
        assertFalse(mapper.writeValueAsString(attributes).contains("Echo name canary"));
        List<PlanVariableSuggestion> dynamicValue = service.getVariableSuggestions(new PlanVariableAutocompleteRequest(
            plan.getId().toString(), selected.getId().toString(), "text", plan, null, "currentArtefact.dynamicName"));
        assertTrue(dynamicValue.contains(new PlanVariableSuggestion("currentArtefact.dynamicName.value", "string", false)));
        assertEquals("Echo name canary", new step.expressions.ExpressionHandler().evaluateGroovyExpression(
            "currentArtefact.attributes.name", java.util.Map.of("currentArtefact", selected)));
        List<PlanVariableSuggestion> reportProperties = service.getVariableSuggestions(new PlanVariableAutocompleteRequest(
            plan.getId().toString(), selected.getId().toString(), "text", plan, null, "currentReport"));
        assertTrue(reportProperties.contains(new PlanVariableSuggestion("currentReport.attachments", "list", true, true)));
        List<PlanVariableSuggestion> attachmentProperties = service.getVariableSuggestions(new PlanVariableAutocompleteRequest(
            plan.getId().toString(), selected.getId().toString(), "text", plan, null, "currentReport.attachments[0]"));
        assertTrue(attachmentProperties.contains(new PlanVariableSuggestion("currentReport.attachments[0].name", "string", false, false)));
        assertTrue(attachmentProperties.contains(new PlanVariableSuggestion("currentReport.attachments[0].mimeType", "string", false, false)));
        ReportNode report = new ReportNode();
        AttachmentMeta attachment = new AttachmentMeta();
        attachment.setName("Attachment name canary");
        report.setAttachments(List.of(attachment));
        assertEquals("Attachment name canary", new step.expressions.ExpressionHandler().evaluateGroovyExpression(
            "currentReport.attachments[0].name", java.util.Map.of("currentReport", report)));
        assertTrue(service.getVariableSuggestions(new PlanVariableAutocompleteRequest(plan.getId().toString(),
            selected.getId().toString(), "text", plan, null, "currentArtefact[0]")).isEmpty());
        assertHttpStatus(400, () -> service.getVariableSuggestions(new PlanVariableAutocompleteRequest(
            plan.getId().toString(), selected.getId().toString(), "text", plan, null, "currentReport.attachments[runCode()]")));
        assertTrue(service.getVariableSuggestions(new PlanVariableAutocompleteRequest(plan.getId().toString(),
            selected.getId().toString(), "text", plan, null, "host")).isEmpty());
        assertHttpStatus(400, () -> service.getVariableSuggestions(new PlanVariableAutocompleteRequest(
            plan.getId().toString(), selected.getId().toString(), "text", plan, null, "currentArtefact.getClass()")));
    }

    @Test
    public void loadsPersistedPlansChecksAccessAndRejectsInvalidContext() {
        GlobalContext context = new GlobalContext();
        context.setConfiguration(new Configuration());
        Plan plan = plan(new Echo());
        Service service = new Service(context, object -> true);
        service.planAccessor = new InMemoryPlanAccessor();
        service.planAccessor.save(plan);
        String nodeId = plan.getRoot().getId().toString();
        assertFalse(service.getVariableSuggestions(new PlanVariableAutocompleteRequest(plan.getId().toString(), nodeId, "text", null, null)).isEmpty());
        assertSame(plan, service.checkedPlan);
        assertHttpStatus(400, () -> service.getVariableSuggestions(new PlanVariableAutocompleteRequest(plan.getId().toString(), "missing", "text", null, null)));
        assertHttpStatus(400, () -> service.getVariableSuggestions(new PlanVariableAutocompleteRequest("invalid", nodeId, "text", null, null)));
        assertHttpStatus(404, () -> service.getVariableSuggestions(new PlanVariableAutocompleteRequest(new ObjectId().toString(), nodeId, "text", null, null)));
        assertHttpStatus(400, () -> service.getVariableSuggestions(new PlanVariableAutocompleteRequest(new ObjectId().toString(), nodeId, "text", plan, null)));
        service.denyAccess = true;
        assertHttpStatus(403, () -> service.getVariableSuggestions(new PlanVariableAutocompleteRequest(plan.getId().toString(), nodeId, "text", null, null)));
    }

    private static void assertHttpStatus(int status, ThrowingRunnable request) {
        ControllerServiceException exception = assertThrows(ControllerServiceException.class, request);
        try (var response = new ErrorFilter().toResponse(exception)) {
            assertEquals(status, response.getStatus());
            assertEquals(MediaType.APPLICATION_JSON_TYPE, response.getMediaType());
        }
    }

    private static class Service extends PlanServices {
        private final GlobalContext context;
        private final ObjectPredicate predicate;
        private final Session<User> session = new Session<>();
        private AbstractIdentifiableObject checkedPlan;
        private boolean denyAccess;

        Service(GlobalContext context, ObjectPredicate predicate) {
            this.context = context;
            this.predicate = predicate;
            session.setUser(new User());
        }

        @Override protected GlobalContext getContext() { return context; }
        @Override protected ObjectPredicate getObjectPredicate() { return predicate; }
        @Override protected Session<User> getSession() { return session; }
        @Override protected void assertEntityIsReadableInContext(AbstractIdentifiableObject entity) {
            checkedPlan = entity;
            if (denyAccess) {
                throw new ControllerServiceException(403, "Plan access denied");
            }
        }
    }
}
