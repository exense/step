package step.core.plans;

import org.junit.Test;
import step.artefacts.CallFunction;
import step.artefacts.Echo;
import step.artefacts.ForBlock;
import step.artefacts.Sequence;
import step.artefacts.Set;
import step.artefacts.TestSet;
import step.artefacts.ThreadGroup;
import step.core.artefacts.AbstractArtefact;
import step.core.artefacts.ChildrenBlock;
import step.core.dynamicbeans.DynamicValue;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class PlanVariableSuggestionsTest {
    private final PlanVariableSuggestions suggestions = new PlanVariableSuggestions();

    @Test
    public void followsLexicalScopeAndKeywordExecutionOrder() {
        Sequence root = new Sequence();
        Set outer = variable("customer");
        Sequence closedScope = new Sequence();
        closedScope.addChild(variable("hidden"));
        CallFunction keyword = new CallFunction();
        Echo before = new Echo();
        Echo after = new Echo();
        keyword.setBefore(block(before));
        keyword.setAfter(block(after));
        Echo following = new Echo();
        Set dynamicName = variable("unused");
        dynamicName.setKey(new DynamicValue<>("throw new AssertionError('must not run')", "groovy"));
        root.setChildren(List.of(outer, closedScope, dynamicName, keyword, following, variable("future")));
        Plan plan = plan(root);

        Map<String, String> beforeNames = names(plan, before);
        assertEquals("string", beforeNames.get("customer"));
        assertFalse(beforeNames.containsKey("output"));
        assertFalse(beforeNames.containsKey("previous"));
        Map<String, String> afterNames = names(plan, after);
        assertEquals("object", afterNames.get("output"));
        assertEquals("object", afterNames.get("previous"));
        Map<String, String> followingNames = names(plan, following);
        assertEquals("object", followingNames.get("previous"));
        assertFalse(followingNames.containsKey("output"));
        assertFalse(followingNames.containsKey("hidden"));
        assertFalse(followingNames.containsKey("future"));
        assertFalse(followingNames.containsKey("unused"));
        assertEquals("Plan", followingNames.get("plan"));
        assertFalse(followingNames.containsKey("context"));
        assertTrue(suggestions.getSuggestions(plan, following.getId().toString(), List.of(), true).stream()
            .anyMatch(s -> s.expression().equals("context")));
    }

    @Test
    public void limitsLoopAndThreadVariablesToTheirRuntimeScopes() {
        ForBlock loop = new ForBlock();
        Echo beforeLoop = new Echo();
        Echo body = new Echo();
        Echo afterLoop = new Echo();
        loop.setBefore(block(beforeLoop));
        loop.setChildren(List.of(variable("iterationOnly"), body));
        loop.setAfter(block(afterLoop));
        Plan plan = plan(loop);
        assertFalse(names(plan, loop).containsKey("counter"));
        assertFalse(names(plan, beforeLoop).containsKey("counter"));
        assertEquals("number", names(plan, body).get("counter"));
        assertTrue(names(plan, body).containsKey("iterationOnly"));
        assertFalse(names(plan, afterLoop).containsKey("counter"));
        assertFalse(names(plan, afterLoop).containsKey("iterationOnly"));

        ThreadGroup group = new ThreadGroup();
        Echo iteration = new Echo();
        Echo afterThread = new Echo();
        Echo afterGroup = new Echo();
        group.setBeforeThread(block(variable("threadOnly")));
        group.setChildren(List.of(variable("iterationOnly"), iteration));
        group.setAfterThread(block(afterThread));
        group.setAfter(block(afterGroup));
        Plan threads = plan(group);
        assertTrue(names(threads, iteration).keySet().containsAll(List.of("threadOnly", "iterationOnly", "userId", "gcounter", "literationId")));
        assertTrue(names(threads, afterThread).keySet().containsAll(List.of("threadOnly", "userId")));
        assertFalse(names(threads, afterThread).containsKey("iterationOnly"));
        assertFalse(names(threads, afterThread).containsKey("literationId"));
        assertFalse(names(threads, afterGroup).containsKey("threadOnly"));
        assertFalse(names(threads, afterGroup).containsKey("userId"));

        TestSet parallel = new TestSet();
        Echo parallelChild = new Echo();
        parallel.setChildren(List.of(variable("parallelSibling"), parallelChild));
        assertFalse(names(plan(parallel), parallelChild).containsKey("parallelSibling"));
    }

    private Map<String, String> names(Plan plan, AbstractArtefact node) {
        return suggestions.getSuggestions(plan, node.getId().toString(), List.of(), false).stream()
            .collect(Collectors.toMap(PlanVariableSuggestion::expression, PlanVariableSuggestion::returnType));
    }

    static Set variable(String name) {
        Set set = new Set();
        set.setKey(new DynamicValue<>(name));
        set.setValue(new DynamicValue<>("value"));
        return set;
    }

    static ChildrenBlock block(AbstractArtefact... steps) {
        ChildrenBlock block = new ChildrenBlock();
        block.setSteps(List.of(steps));
        return block;
    }

    static Plan plan(AbstractArtefact root) {
        Plan plan = new Plan();
        plan.setRoot(root);
        return plan;
    }
}
