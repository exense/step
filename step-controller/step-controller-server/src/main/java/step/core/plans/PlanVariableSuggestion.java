package step.core.plans;

public record PlanVariableSuggestion(String expression, String returnType, boolean expandable, boolean indexable) {
    public PlanVariableSuggestion(String expression, String returnType) {
        this(expression, returnType, !java.util.Set.of("string", "number", "boolean", "unknown", "date").contains(returnType));
    }

    public PlanVariableSuggestion(String expression, String returnType, boolean expandable) {
        this(expression, returnType, expandable, "list".equals(returnType));
    }
}
