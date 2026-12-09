package step.core.plans;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import org.bson.types.ObjectId;
import step.attachments.AttachmentMeta;
import step.core.accessors.DefaultJacksonMapperProvider;
import step.core.artefacts.AbstractArtefact;
import step.core.artefacts.ChildrenBlock;
import step.core.artefacts.reports.ReportNode;
import step.core.dynamicbeans.DynamicValue;
import step.core.reports.Error;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Reads model types and literal map keys only; never invokes bean getters or evaluates Groovy. */
class PlanVariableProperties {
    private static final Pattern IDENTIFIER = Pattern.compile("[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*");
    private static final Pattern PATH_PART = Pattern.compile("(" + IDENTIFIER.pattern() + ")((?:\\[-?\\d+\\])*)");
    private final ObjectMapper mapper = DefaultJacksonMapperProvider.getObjectMapper();

    private record Shape(JavaType type, Map<String, Shape> knownProperties) {}
    private record PathPart(String name, int indices) {}

    List<PlanVariableSuggestion> getSuggestions(Plan plan, AbstractArtefact selected,
                                                Map<String, PlanVariableSuggestion> variables, String parentExpression) {
        String[] path = parentExpression.split("\\.", -1);
        if (path.length > 32) {
            throw new IllegalArgumentException("A variable property path is required");
        }
        List<PathPart> parts = java.util.Arrays.stream(path).map(this::parsePart).toList();
        if (!variables.containsKey(parts.getFirst().name())) {
            return new ArrayList<>();
        }
        Shape shape = switch (parts.getFirst().name()) {
            case "currentArtefact" -> artefact(selected);
            case "plan" -> new Shape(mapper.constructType(Plan.class), Map.of(
                "root", artefact(plan.getRoot()), "attributes", stringMap(plan.getAttributes())));
            case "currentReport", "report", "callReport" -> shape(ReportNode.class);
            default -> shape(Object.class);
        };
        for (int i = 0; i < parts.size() && shape != null; i++) {
            PathPart part = parts.get(i);
            if (i > 0) {
                shape = properties(shape).get(part.name());
            }
            for (int index = 0; index < part.indices() && shape != null; index++) {
                JavaType elementType = isIndexable(shape.type()) ? shape.type().getContentType() : null;
                shape = elementType == null ? null : new Shape(elementType, Map.of());
            }
        }
        if (shape == null) {
            return new ArrayList<>();
        }
        return properties(shape).entrySet().stream()
            .map(entry -> new PlanVariableSuggestion(parentExpression + "." + entry.getKey(),
                typeName(entry.getValue().type()), entry.getValue().type().getRawClass() != Object.class && !isScalar(entry.getValue().type()),
                isIndexable(entry.getValue().type())))
            .sorted(Comparator.comparing(PlanVariableSuggestion::expression))
            .collect(Collectors.toList());
    }

    private PathPart parsePart(String value) {
        var matcher = PATH_PART.matcher(value);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("A variable property path is required");
        }
        return new PathPart(matcher.group(1), (int) matcher.group(2).chars().filter(character -> character == '[').count());
    }

    private Shape artefact(AbstractArtefact artefact) {
        return artefact == null ? shape(AbstractArtefact.class) : new Shape(mapper.constructType(artefact.getClass()),
            Map.of("attributes", stringMap(artefact.getAttributes())));
    }

    private Shape stringMap(Map<String, String> values) {
        Map<String, Shape> keys = new LinkedHashMap<>();
        if (values != null) {
            values.keySet().stream().filter(key -> IDENTIFIER.matcher(key).matches())
                .forEach(key -> keys.put(key, shape(String.class)));
        }
        return new Shape(mapper.constructType(Map.class), keys);
    }

    private Shape shape(Class<?> type) {
        return new Shape(mapper.constructType(type), Map.of());
    }

    private Map<String, Shape> properties(Shape shape) {
        JavaType type = shape.type();
        Map<String, Shape> result = new LinkedHashMap<>();
        Class<?> raw = type.getRawClass();
        if (!isScalar(type) && (AbstractArtefact.class.isAssignableFrom(raw) || ReportNode.class.isAssignableFrom(raw)
            || Plan.class.isAssignableFrom(raw) || DynamicValue.class.isAssignableFrom(raw) || AttachmentMeta.class.isAssignableFrom(raw)
            || raw == ChildrenBlock.class || raw == Error.class)) {
            for (BeanPropertyDefinition property : mapper.getSerializationConfig().introspect(type).findProperties()) {
                if (property.getGetter() != null && IDENTIFIER.matcher(property.getInternalName()).matches()) {
                    result.put(property.getInternalName(), new Shape(property.getGetter().getType(), Map.of()));
                }
            }
        }
        result.putAll(shape.knownProperties());
        return result;
    }

    private boolean isScalar(JavaType type) {
        Class<?> raw = type.getRawClass();
        return raw.isPrimitive() || raw.isEnum() || CharSequence.class.isAssignableFrom(raw)
            || Number.class.isAssignableFrom(raw) || raw == Boolean.class || raw == Character.class
            || raw == ObjectId.class || java.util.Date.class.isAssignableFrom(raw);
    }

    private boolean isIndexable(JavaType type) {
        return Collection.class.isAssignableFrom(type.getRawClass()) || type.isArrayType();
    }

    private String typeName(JavaType type) {
        Class<?> raw = type.getRawClass();
        if (raw == boolean.class || raw == Boolean.class) {
            return "boolean";
        }
        if (Number.class.isAssignableFrom(raw) || raw.isPrimitive() && raw != char.class) {
            return "number";
        }
        if (java.util.Date.class.isAssignableFrom(raw)) {
            return "date";
        }
        if (isScalar(type)) {
            return "string";
        }
        if (raw == Object.class) {
            return "unknown";
        }
        if (Map.class.isAssignableFrom(raw)) {
            return "object";
        }
        if (isIndexable(type)) {
            return "list";
        }
        return raw.getSimpleName();
    }
}
