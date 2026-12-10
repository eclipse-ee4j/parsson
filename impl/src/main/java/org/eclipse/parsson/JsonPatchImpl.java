/*
 * Copyright (c) 2015, 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0, which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * This Source Code may also be made available under the following Secondary
 * Licenses when the conditions for such availability set forth in the
 * Eclipse Public License v. 2.0 are satisfied: GNU General Public License,
 * version 2 with the GNU Classpath Exception, which is available at
 * https://www.gnu.org/software/classpath/license.html.
 *
 * SPDX-License-Identifier: EPL-2.0 OR GPL-2.0 WITH Classpath-exception-2.0
 */

package org.eclipse.parsson;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonPatch;
import jakarta.json.JsonPatchBuilder;
import jakarta.json.JsonPointer;
import jakarta.json.JsonString;
import jakarta.json.JsonStructure;
import jakarta.json.JsonValue;
import jakarta.json.JsonValue.ValueType;

/**
 * This class is an immutable representation of a JSON Patch as specified in
 * <a href="http://tools.ietf.org/html/rfc6902">RFC 6902</a>.
 * <p>A {@code JsonPatch} can be instantiated with {@link Json#createPatch(JsonArray)}
 * by specifying the patch operations in a JSON Patch. Alternately, it
 * can also be constructed with a {@link JsonPatchBuilder}.
 * </p>
 * The following illustrates both approaches.
 * <p>1. Construct a JsonPatch with a JSON Patch.
 * <pre>{@code
 *   JsonArray contacts = ... // The target to be patched
 *   JsonArray patch = ...  ; // JSON Patch
 *   JsonPatch jsonpatch = Json.createPatch(patch);
 *   JsonArray result = jsonpatch.apply(contacts);
 * } </pre>
 * 2. Construct a JsonPatch with JsonPatchBuilder.
 * <pre>{@code
 *   JsonPatchBuilder builder = Json.createPatchBuilder();
 *   JsonArray result = builder.add("/John/phones/office", "1234-567")
 *                             .remove("/Amy/age")
 *                             .build()
 *                             .apply(contacts);
 * } </pre>
 *
 * @since 1.1
 */
public class JsonPatchImpl implements JsonPatch {

    private final JsonArray patch;
    private final JsonContext jsonContext;

    /**
     * Constructs a JsonPatchImpl
     * @param patch the JSON Patch
     */
    public JsonPatchImpl(JsonArray patch, JsonContext jsonContext) {
        this.patch = patch;
        this.jsonContext = jsonContext;
    }

    /**
     * Compares this {@code JsonPatchImpl} with another object.
     * @param obj the object to compare this {@code JsonPatchImpl} against
     * @return true if the given object is a {@code JsonPatchImpl} with the same
     * reference tokens as this one, false otherwise.
     */
    @Override
    public boolean equals(Object obj) {
        if (this == obj)
            return true;
        if (obj == null || obj.getClass() != JsonPatchImpl.class)
            return false;
        return patch.equals(((JsonPatchImpl)obj).patch);
    }

    /**
     * Returns the hash code value for this {@code JsonPatchImpl}.
     *
     * @return the hash code value for this {@code JsonPatchImpl} object
     */
    @Override
    public int hashCode() {
        return patch.hashCode();
    }

    /**
     * Returns the JSON Patch text
     * @return the JSON Patch text
     */
    @Override
    public String toString() {
        return patch.toString();
    }

    /**
     * Applies the patch operations to the specified {@code target}.
     * The target is not modified by the patch.
     *
     * @param target the target to apply the patch operations
     * @return the transformed target after the patch
     * @throws JsonException if the supplied JSON Patch is malformed or if
     *    it contains references to non-existing members
     */
    @Override
    public JsonStructure apply(JsonStructure target) {

        JsonStructure result = target;

        for (JsonValue operation: patch) {
            if (operation.getValueType() != ValueType.OBJECT) {
                throw new JsonException(JsonMessages.PATCH_MUST_BE_ARRAY());
            }
            result = apply(result, (JsonObject) operation);
        }
        return result;
    }

    @Override
    public JsonArray toJsonArray() {
        return patch;
    }

    /**
     * Generates a JSON Patch from the source and target {@code JsonStructure}.
     * The generated JSON Patch need not be unique.
     * @param source the source
     * @param target the target, must be the same type as the source
     * @return a JSON Patch which when applied to the source, yields the target
     */
    static JsonArray diff(JsonStructure source, JsonStructure target, JsonContext jsonContext) {
        return (new DiffGenerator(jsonContext)).diff(source, target);
    }

    /**
     * Applies a JSON Patch operation to the target.
     * @param target the target to apply the operation
     * @param operation the JSON Patch operation
     * @return the target after the patch
     */
    private JsonStructure apply(JsonStructure target, JsonObject operation) {

        JsonPointer pointer = getPointer(operation, "path");
        JsonPointer from;
        JsonString op = operation.getJsonString("op");
        if (op == null) {
            throw new JsonException(JsonMessages.PATCH_OPERATION_MISSING());
        }
        switch (Operation.fromOperationName(op.getString())) {
            case ADD:
                return pointer.add(target, getValue(operation));
            case REPLACE:
                return pointer.replace(target, getValue(operation));
            case REMOVE:
                return pointer.remove(target);
            case COPY:
                from = getPointer(operation, "from");
                return pointer.add(target, from.getValue(target));
            case MOVE:
                // Check if from is a proper prefix of path
                String dest = operation.getString("path");
                String src = operation.getString("from");
                if (dest.startsWith(src) && src.length() < dest.length()) {
                    throw new JsonException(JsonMessages.PATCH_MOVE_PROPER_PREFIX(src, dest));
                }
                from = getPointer(operation, "from");
                // Check if 'from' exists in target object
                if (!from.containsValue(target)) {
                    throw new JsonException(JsonMessages.PATCH_MOVE_TARGET_NULL(src));
                }
                if (pointer.equals(from)) {
                    // nop
                    return target;
                }
                return pointer.add(from.remove(target), from.getValue(target));
            case TEST:
                if (! getValue(operation).equals(pointer.getValue(target))) {
                    throw new JsonException(JsonMessages.PATCH_TEST_FAILED(operation.getString("path"), getValue(operation).toString()));
                }
                return target;
            default:
                throw new JsonException(JsonMessages.PATCH_ILLEGAL_OPERATION(operation.getString("op")));
        }
    }

    private JsonPointer getPointer(JsonObject operation, String member) {
        JsonString pointerString = operation.getJsonString(member);
        if (pointerString == null) {
            missingMember(operation.getString("op"), member);
        }
        return new JsonPointerImpl(pointerString.getString(), jsonContext);
    }

    private JsonValue getValue(JsonObject operation) {
        JsonValue value = operation.get("value");
        if (value == null) {
            missingMember(operation.getString("op"), "value");
        }
        return value;
    }

    private void missingMember(String op, String  member) {
        throw new JsonException(JsonMessages.PATCH_MEMBER_MISSING(op, member));
    }

    static class DiffGenerator {
        // Allow small patches even when the search is disabled or has a low depth limit.
        private static final int MIN_ARRAY_EDIT_BUDGET = 128;

        private JsonPatchBuilder builder;
        private final JsonContext jsonContext;

        DiffGenerator(JsonContext jsonContext) {
            this.jsonContext = jsonContext;
        }

        JsonArray diff(JsonStructure source, JsonStructure target) {
            builder = new JsonPatchBuilderImpl(jsonContext);
            diff("", source, target);
            return builder.build().toJsonArray();
        }

        private void diff(String path, JsonValue source, JsonValue target) {
            if (source.equals(target)) {
                return;
            }
            ValueType s = source.getValueType();
            ValueType t = target.getValueType();
            if (s == ValueType.OBJECT && t == ValueType.OBJECT) {
                diffObject(path, (JsonObject) source, (JsonObject) target);
            } else if (s == ValueType.ARRAY && t == ValueType.ARRAY) {
                diffArray(path, (JsonArray) source, (JsonArray) target);
            } else {
                builder.replace(path, target);
            }
        }

        private void diffObject(String path, JsonObject source, JsonObject target) {
            source.forEach((key, value) -> {
                if (target.containsKey(key)) {
                    diff(path + '/' + Json.encodePointer(key), value, target.get(key));
                } else {
                    builder.remove(path + '/' + Json.encodePointer(key));
                }
            });
            target.forEach((key, value) -> {
                if (! source.containsKey(key)) {
                    builder.add(path + '/' + Json.encodePointer(key), value);
                }
            });
        }

        /*
         * For array element diff, find the elements that are common to both arrays and
         * generate operations for the elements in between. We modify the algorithm to
         * generate a replace if possible. Operations are generated from the start of the
         * array, so the index of each one is its position in the target.
         */
        private void diffArray(String path, JsonArray source, JsonArray target) {
            int maxDepth = jsonContext.maxDiffDepth();
            int editBudget = Math.max(MIN_ARRAY_EDIT_BUDGET, 2 * maxDepth);
            if (Math.abs(source.size() - target.size()) > editBudget) {
                builder.replace(path, target);
                return;
            }

            ArrayAlignment alignment = ArrayAlignment.align(source, target, maxDepth);
            if (alignment.isApproximate() && (hasNoMatchedElements(alignment, target.size())
                    || isReplacingArrayCheaper(alignment, editBudget))) {
                builder.replace(path, target);
                return;
            }
            for (ArrayAlignment.Hunk hunk : alignment.hunks()) {
                int sourceStart = hunk.sourceStart();
                int targetStart = hunk.targetStart();
                int sourceLength = hunk.sourceLength();
                int targetLength = hunk.targetLength();
                int paired = Math.min(sourceLength, targetLength);
                for (int i = 0; i < paired; i++) {
                    String elementPath = path + '/' + (targetStart + i);
                    JsonValue targetElement = target.get(targetStart + i);
                    if (hunk.isSearched()) {
                        diff(elementPath, source.get(sourceStart + i), targetElement);
                    } else {
                        builder.replace(elementPath, targetElement);
                    }
                }
                for (int i = paired; i < targetLength; i++) {
                    builder.add(path + '/' + (targetStart + i), target.get(targetStart + i));
                }
                for (int i = paired; i < sourceLength; i++) {
                    builder.remove(path + '/' + (targetStart + paired));
                }
            }
        }

        // Adjacent changes merge into a single hunk, so any matched elements leave a gap in the target.
        private static boolean hasNoMatchedElements(ArrayAlignment alignment, int targetSize) {
            return alignment.hunks().size() == 1 && alignment.hunks().get(0).targetLength() == targetSize;
        }

        private static boolean isReplacingArrayCheaper(ArrayAlignment alignment, int editBudget) {
            for (ArrayAlignment.Hunk hunk : alignment.hunks()) {
                // Count each paired element once, plus any unpaired additions or removals.
                int edits = Math.max(hunk.sourceLength(), hunk.targetLength());
                if (edits > editBudget) {
                    return true;
                }
                editBudget -= edits;
            }
            return false;
        }
    }
}
