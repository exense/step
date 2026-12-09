package step.core.plans;

import java.util.List;

/** The optional plan snapshot includes unsaved editor changes. Parameter values are not needed. */
public record PlanVariableAutocompleteRequest(String planId, String nodeId, String field, Plan plan,
                                              List<String> executionParameterNames, String parentExpression) {
    public PlanVariableAutocompleteRequest(String planId, String nodeId, String field, Plan plan,
                                           List<String> executionParameterNames) {
        this(planId, nodeId, field, plan, executionParameterNames, null);
    }
}
