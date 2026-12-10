package step.core.plans;

import step.artefacts.AbstractForBlock;
import step.artefacts.CallFunction;
import step.artefacts.ForBlock;
import step.artefacts.Set;
import step.artefacts.Switch;
import step.artefacts.TestSet;
import step.artefacts.ThreadGroup;
import step.automation.packages.AutomationPackageEntity;
import step.core.artefacts.AbstractArtefact;
import step.core.artefacts.ChildrenBlock;
import step.core.dynamicbeans.DynamicValue;
import step.core.execution.ExecutionContextBindings;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Design-time names only: never evaluates expressions, executes steps, or reads runtime values. */
public class PlanVariableSuggestions {

    public List<PlanVariableSuggestion> getSuggestions(Plan plan, String nodeId,
                                                       Collection<PlanVariableSuggestion> globals,
                                                       boolean sensitiveBindings) {
        return getSuggestions(plan, nodeId, globals, sensitiveBindings, null);
    }

    public List<PlanVariableSuggestion> getSuggestions(Plan plan, String nodeId,
                                                       Collection<PlanVariableSuggestion> globals,
                                                       boolean sensitiveBindings, String parentExpression) {
        List<AbstractArtefact> path = new ArrayList<>();
        if (plan == null || !findPath(plan.getRoot(), nodeId, path)) {
            throw new IllegalArgumentException("The selected node does not exist in the plan");
        }
        Map<String, PlanVariableSuggestion> suggestions = new LinkedHashMap<>();
        globals.forEach(suggestion -> add(suggestions, suggestion.expression(), suggestion.returnType()));
        if (sensitiveBindings) {
            add(suggestions, "context", "ExecutionContext");
            add(suggestions, "variables", "VariablesManager");
            add(suggestions, ExecutionContextBindings.BINDING_RESOURCE_MANAGER, "ResourceManager");
        }
        for (int i = 0; i + 1 < path.size(); i++) {
            AbstractArtefact parent = path.get(i);
            AbstractArtefact child = path.get(i + 1);
            addEnclosingVariables(suggestions, parent, child);
            for (AbstractArtefact preceding : precedingInScope(parent, child)) {
                addCompletedStep(suggestions, preceding);
            }
        }
        // These bindings are assigned by ArtefactHandler and ExecutionContextBindings after user variables.
        add(suggestions, "currentArtefact", "AbstractArtefact");
        add(suggestions, "currentReport", "ReportNode");
        add(suggestions, "plan", "Plan");
        if (plan.getCustomField(AutomationPackageEntity.AUTOMATION_PACKAGE_ID) != null) {
            add(suggestions, ExecutionContextBindings.BINDING_AP, "string");
        }
        if (parentExpression != null && !parentExpression.isEmpty()) {
            return new PlanVariableProperties().getSuggestions(plan, path.getLast(), suggestions, parentExpression);
        }
        return suggestions.values().stream()
            .sorted(Comparator.comparing(PlanVariableSuggestion::expression))
            .collect(Collectors.toList());
    }

    private boolean findPath(AbstractArtefact node, String nodeId, List<AbstractArtefact> path) {
        if (node == null) {
            return false;
        }
        path.add(node);
        if (node.getId().toString().equals(nodeId)) {
            return true;
        }
        for (AbstractArtefact child : node.allChildren()) {
            if (findPath(child, nodeId, path)) {
                return true;
            }
        }
        path.remove(path.size() - 1);
        return false;
    }

    private List<AbstractArtefact> precedingInScope(AbstractArtefact parent, AbstractArtefact child) {
        List<AbstractArtefact> siblings = parent.allChildren();
        int index = siblings.indexOf(child);
        List<AbstractArtefact> preceding = siblings.subList(0, index);
        if ((parent instanceof TestSet || parent instanceof Switch) && parent.getChildren().contains(child)) {
            return steps(parent.getBefore());
        }
        // Loop iterations and thread sessions have their own report-node scopes. Their variables do not
        // leak into the enclosing after block or between thread/iteration blocks.
        if (parent instanceof AbstractForBlock && steps(parent.getAfter()).contains(child)) {
            return sameBlockPreceding(parent.getBefore(), parent.getAfter(), child);
        }
        if (parent instanceof ThreadGroup threadGroup) {
            if (steps(parent.getAfter()).contains(child)) {
                return sameBlockPreceding(parent.getBefore(), parent.getAfter(), child);
            }
            if (steps(threadGroup.getAfterThread()).contains(child)) {
                List<AbstractArtefact> result = new ArrayList<>(steps(parent.getBefore()));
                result.addAll(sameBlockPreceding(threadGroup.getBeforeThread(), threadGroup.getAfterThread(), child));
                return result;
            }
        }
        return preceding;
    }

    private List<AbstractArtefact> sameBlockPreceding(ChildrenBlock before, ChildrenBlock block, AbstractArtefact child) {
        List<AbstractArtefact> result = new ArrayList<>(steps(before));
        List<AbstractArtefact> siblings = steps(block);
        result.addAll(siblings.subList(0, siblings.indexOf(child)));
        return result;
    }

    private List<AbstractArtefact> steps(ChildrenBlock block) {
        return block == null || block.getSteps() == null ? List.of() : block.getSteps();
    }

    private void addEnclosingVariables(Map<String, PlanVariableSuggestion> suggestions, AbstractArtefact parent,
                                        AbstractArtefact child) {
        boolean main = parent.getChildren() != null && parent.getChildren().contains(child);
        boolean after = steps(parent.getAfter()).contains(child);
        if (main && parent instanceof AbstractForBlock loop) {
            add(suggestions, literalName(loop.getItem()), loop instanceof ForBlock ? "number" : "unknown");
            add(suggestions, literalName(loop.getGlobalCounter()), "number");
            add(suggestions, literalName(loop.getUserItem()), "number");
        }
        if (parent instanceof ThreadGroup threadGroup) {
            if (main || steps(threadGroup.getBeforeThread()).contains(child) || steps(threadGroup.getAfterThread()).contains(child)) {
                add(suggestions, literalName(threadGroup.getUserItem()), "number");
            }
            if (main) {
                add(suggestions, literalName(threadGroup.getItem()), "number");
                add(suggestions, literalName(threadGroup.getLocalItem()), "number");
            }
        }
        if (parent instanceof CallFunction && (main || after)) {
            add(suggestions, "output", "object");
            add(suggestions, "previous", "object");
            if (main || parent.getChildren() != null && !parent.getChildren().isEmpty()) {
                add(suggestions, "callReport", "ReportNode");
            }
        }
    }

    private void addCompletedStep(Map<String, PlanVariableSuggestion> suggestions, AbstractArtefact artefact) {
        if (artefact instanceof Set set) {
            addSetVariable(suggestions, set);
        }
        if (artefact instanceof CallFunction) {
            add(suggestions, "previous", "object");
            if (artefact.getChildren() != null && !artefact.getChildren().isEmpty()) {
                Map<String, PlanVariableSuggestion> localVariables = new LinkedHashMap<>();
                steps(artefact.getBefore()).forEach(step -> addCompletedStep(localVariables, step));
                artefact.getChildren().forEach(child -> addKeywordExports(suggestions, child, localVariables.keySet()));
                steps(artefact.getAfter()).forEach(child -> addKeywordExports(suggestions, child, localVariables.keySet()));
            }
        }
        add(suggestions, "report", "ReportNode");
    }

    private void addSetVariable(Map<String, PlanVariableSuggestion> suggestions, Set set) {
        DynamicValue<String> value = set.getValue();
        add(suggestions, literalName(set.getKey()), value != null && !value.isDynamic() ? "string" : "unknown");
    }

    private void addKeywordExports(Map<String, PlanVariableSuggestion> suggestions, AbstractArtefact artefact,
                                   java.util.Set<String> localVariables) {
        if (artefact instanceof Set set && !localVariables.contains(literalName(set.getKey()))) {
            addSetVariable(suggestions, set);
        }
        for (AbstractArtefact child : artefact.allChildren()) {
            // A nested keyword's own callReport redirects its body/after Sets to a different parent scope.
            if (artefact instanceof CallFunction && artefact.getChildren() != null && !artefact.getChildren().isEmpty()
                && !steps(artefact.getBefore()).contains(child)) {
                continue;
            }
            Map<String, PlanVariableSuggestion> enclosingVariables = new LinkedHashMap<>();
            addEnclosingVariables(enclosingVariables, artefact, child);
            java.util.Set<String> childLocals = new HashSet<>(localVariables);
            childLocals.addAll(enclosingVariables.keySet());
            addKeywordExports(suggestions, child, childLocals);
        }
    }

    private String literalName(DynamicValue<String> value) {
        return value == null || value.isDynamic() ? null : value.getValue();
    }

    private void add(Map<String, PlanVariableSuggestion> suggestions, String name, String type) {
        if (name != null && name.matches("[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*") && !name.startsWith("$")) {
            suggestions.put(name, new PlanVariableSuggestion(name, type));
        }
    }
}
