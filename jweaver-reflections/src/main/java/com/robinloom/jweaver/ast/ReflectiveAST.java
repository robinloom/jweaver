/*
 * Copyright (C) 2026 Robin Kösters
 * mail[at]robinloom[dot]com
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.robinloom.jweaver.ast;

import com.robinloom.jweaver.TraversalContext;
import com.robinloom.jweaver.Weaver;
import com.robinloom.jweaver.WeavingContext;
import com.robinloom.jweaver.annotation.WeaveIgnore;
import com.robinloom.jweaver.annotation.WeaveName;
import com.robinloom.jweaver.ast.nodes.*;
import com.robinloom.jweaver.lang.ExpansionPolicy;
import com.robinloom.jweaver.lang.FieldExtractor;
import com.robinloom.jweaver.lang.TypeNormalizer;
import com.robinloom.jweaver.util.SensitivityDetection;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Builds a reflective, acyclic object tree from arbitrary Java objects.
 * <p>
 * The {@code ReflectiveAST} is the core traversal engine of JWeaver. It inspects
 * an object graph using reflection and transforms it into a structured tree of
 * {@link ReflectiveNode}s, which can then be rendered by different {@link Weaver}
 * implementations.
 * <p>
 * The resulting structure is always a <b>tree</b>, never a graph. Cycles and
 * repeated object references are detected via a {@link TraversalContext} and
 * traversal is stopped once an object has already been visited or a configured
 * depth limit is reached.
 * <p>
 * During traversal, the following rules apply:
 * <ul>
 *     <li>Simple types are converted directly into {@link PropertyNode}s.</li>
 *     <li>Collections, arrays, and maps are represented as {@link SequenceNode}s.</li>
 *     <li>Map entries are represented as {@link MapEntryNode}s.</li>
 *     <li>Complex objects are expanded into {@link ObjectNode}s based on their fields.</li>
 *     <li>Fields annotated with {@link WeaveIgnore} are skipped.</li>
 *     <li>Sensitive fields are masked via {@link SensitivityDetection}.</li>
 * </ul>
 * <p>
 * The output is deterministic: sets and maps without a defined iteration order
 * (e.g. {@code HashSet}, {@code Set.of}, {@code HashMap}, {@code Map.of}) are
 * rendered in a stable, sorted order instead of the JVM-dependent one. Ordered
 * containers (lists, arrays, {@code LinkedHashMap}, {@code TreeMap},
 * {@code EnumSet}, ...) keep their own order.
 * <p>
 * The traversal state lives in the {@link WeavingContext}, so it is shared with every
 * nested weaving step of the same operation, such as a {@code TypeWeaver} that
 * weaves the contents of an {@code Optional}.
 * <p>
 * This class is intentionally not thread-safe and is expected to be used per
 * weaving operation.
 */
public class ReflectiveAST {

    private final ASTOptions options;
    private final FieldExtractor fieldExtractor = new FieldExtractor();

    public ReflectiveAST() {
        this.options = ASTOptions.defaultOptions();
    }

    ReflectiveAST(ASTOptions options) {
        this.options = options;
    }

    /**
     * Builds a reflective node tree for the given object.
     *
     * @param object the root object to inspect (may be {@code null})
     * @param ctx the weaving context used for value transformation
     * @return the root {@link ReflectiveNode} representing the object
     */
    public ReflectiveNode build(@Nullable Object object, WeavingContext ctx) {
        try {
            if (object == null) {
                return new PropertyNode("root", "null");
            }

            return toNode(object.getClass().getSimpleName(), object, ctx);

        } catch (Throwable t) {
            return new PropertyNode("root", "[error]");
        }
    }

    private ReflectiveNode toNode(@Nullable String name, @Nullable Object value, WeavingContext ctx) {
        if (value == null) {
            return new PropertyNode(name, "null");
        }

        Class<?> type = value.getClass();

        // --- Collection ---
        if (value instanceof Collection<?> collection) {
            return collection(name, collection, ctx);
        }

        // --- Array ---
        if (type.isArray()) {
            return array(name, value, ctx);
        }

        // --- Map.Entry ---
        if (value instanceof Map.Entry<?, ?> entry) {
            return mapEntry(entry, ctx);
        }

        // --- Registered TypeWeaver takes precedence over reflective expansion,
        //     and over generic Map rendering: some JDK types (e.g. Provider) are
        //     incidentally Maps but should not be flattened into their entries ---
        String rendered = ctx.weaveIfKnownType(value);
        if (rendered != null) {
            return new PropertyNode(name, rendered);
        }

        // --- Map ---
        if (value instanceof Map<?, ?> map) {
            return map(name, map, ctx);
        }

        // --- Blacklisted types without a registered weaver ---
        if (ExpansionPolicy.shouldNotExpand(type)) {
            return new PropertyNode(name, value.toString());
        }

        // --- Complex Object ---
        ReflectiveNode node = (name != null)
                ? new ObjectNode(name, type)
                : new ObjectNode(type);

        return object(node, value, ctx);
    }

    private ReflectiveNode object(ReflectiveNode root, Object object, WeavingContext ctx) {
        if (!traversal(ctx).enter(object)) {
            markIfLimited(root, object, ctx);
            return root;
        }

        try {
            List<Field> fields = fieldExtractor.extract(object.getClass());

            for (Field field : fields) {
                try {
                    Object value = readField(field, object);

                    String fieldName;
                    if (field.isAnnotationPresent(WeaveName.class)) {
                        fieldName = field.getAnnotation(WeaveName.class).value();
                    } else {
                        fieldName = field.getName();
                    }

                    if (value == null) {
                        root.addChild(new PropertyNode(fieldName, "null"));
                        continue;
                    }

                    if (SensitivityDetection.isSensitive(field)) {
                        root.addChild(new PropertyNode(fieldName, "***"));
                        continue;
                    }

                    ReflectiveNode child = toNode(fieldName, value, ctx);
                    root.addChild(child);
                } catch (Exception e) {
                    root.addChild(new PropertyNode("[?]", "[?]"));
                }
            }
        } finally {
            traversal(ctx).exit(object);
        }

        return root;
    }

    private ReflectiveNode collection(@Nullable String fieldName, Collection<?> collection, WeavingContext ctx) {
        Class<?> displayType = TypeNormalizer.normalize(collection.getClass());

        if (DeterministicOrder.isUnordered(collection)) {
            return unorderedSequence(fieldName, collection, item -> item, displayType, ctx);
        }

        return sequence(fieldName, collection, collection.size(), displayType, ctx);
    }

    private ReflectiveNode array(@Nullable String fieldName, Object array, WeavingContext ctx) {
        int length = Array.getLength(array);

        List<Object> listView = new ArrayList<>(length);
        for (int i = 0; i < length; i++) {
            listView.add(Array.get(array, i));
        }

        return sequence(fieldName, listView, length, TypeNormalizer.normalize(array.getClass()), ctx);
    }

    private ReflectiveNode map(@Nullable String fieldName, Map<?, ?> map, WeavingContext ctx) {
        Class<?> displayType = TypeNormalizer.normalize(map.getClass());

        if (DeterministicOrder.isUnordered(map)) {
            return unorderedSequence(fieldName, map.entrySet(),
                    entry -> ((Map.Entry<?, ?>) entry).getKey(), displayType, ctx);
        }

        return sequence(fieldName, map.entrySet(), map.size(), displayType, ctx);
    }

    private ReflectiveNode mapEntry(Map.Entry<?, ?> entry, WeavingContext ctx) {
        String key;
        Object rawKey = entry.getKey();
        Object value = entry.getValue();

        if (rawKey == null) {
            key = "null";
        } else {
            String knownKey = ctx.weaveIfKnownType(rawKey);
            key = knownKey != null ? knownKey : rawKey.toString();
        }

        if (value == null) {
            return new PropertyNode(key, "null");
        }

        if (ExpansionPolicy.shouldNotExpand(value.getClass())) {
            String knownValue = ctx.weaveIfKnownType(value);
            return new PropertyNode(key, knownValue != null ? knownValue : value.toString());
        }

        ReflectiveNode node = new MapEntryNode(key);

        sequenceItem(node, entry.getValue(), null, ctx);

        return node;
    }

    private ReflectiveNode sequence(@Nullable String fieldName, Iterable<?> iterable, int size,
                                    Class<?> displayType, WeavingContext ctx) {

        ReflectiveNode root = new SequenceNode(fieldName, displayType, size);

        if (!traversal(ctx).enter(iterable)) {
            return root;
        }

        try {
            addItems(root, iterable, size, ctx);
        } finally {
            traversal(ctx).exit(iterable);
        }

        return root;
    }

    private ReflectiveNode unorderedSequence(@Nullable String fieldName, Iterable<?> iterable,
                                             Function<Object, @Nullable Object> sortKey,
                                             Class<?> displayType, WeavingContext ctx) {
        List<@Nullable Object> items = new ArrayList<>();
        iterable.forEach(items::add);

        ReflectiveNode root = new SequenceNode(fieldName, displayType, items.size());

        if (!traversal(ctx).enter(iterable)) {
            return root;
        }

        try {
            DeterministicOrder.sort(items, sortKey, item -> toNode(null, item, ctx));

            addItems(root, items, items.size(), ctx);
        } finally {
            traversal(ctx).exit(iterable);
        }

        return root;
    }

    private void addItems(ReflectiveNode root, Iterable<?> items, int size, WeavingContext ctx) {
        int i = 0;
        for (Object item : items) {

            if (i >= options.getMaxSequenceLength()) {
                ReflectiveNode child = new PropertyNode((size - i) + " more");
                child.setIndex(i);

                root.addChild(child);
                break;
            }

            sequenceItem(root, item, i, ctx);
            i++;
        }
    }

    private void sequenceItem(ReflectiveNode root, @Nullable Object item, @Nullable Integer index, WeavingContext ctx) {
        if (item == null) {
            ReflectiveNode node = new PropertyNode("null");
            node.setIndex(index);
            root.addChild(node);
            return;
        }

        ReflectiveNode node = toNode(null, item, ctx);
        if (!(item instanceof Map.Entry)) {
            node.setIndex(index);
        }
        root.addChild(node);
    }

    private TraversalContext traversal(WeavingContext ctx) {
        return ctx.traversal(options.getMaxDepth());
    }

    private void markIfLimited(ReflectiveNode root, Object object, WeavingContext ctx) {
        if (!traversal(ctx).isLimitReached() || !(root instanceof ObjectNode node)) {
            return;
        }
        if (fieldExtractor.hasFields(object.getClass())) {
            node.markTruncated();
        }
    }

    Object readField(Field field, Object target) throws ReflectiveOperationException {
        field.setAccessible(true);
        return field.get(target);
    }
}
