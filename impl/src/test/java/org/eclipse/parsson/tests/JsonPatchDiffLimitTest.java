/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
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

package org.eclipse.parsson.tests;

import java.io.StringReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonPatch;
import jakarta.json.JsonReader;
import jakarta.json.JsonStructure;
import jakarta.json.JsonValue;
import jakarta.json.spi.JsonProvider;

import org.eclipse.parsson.api.JsonConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests the depth cap {@link JsonConfig#MAX_DIFF_DEPTH} of {@code Json.createDiff}, set from System property,
 * and the correctness of the array diff in general.
 */
public class JsonPatchDiffLimitTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    // Fixed, so that a failure of the randomized test can be reproduced
    private static final long SEED = 20260326L;

    private static final int DEFAULT_DEPTH = -1;

    @AfterEach
    void tearDown() {
        System.clearProperty(JsonConfig.MAX_DIFF_DEPTH);
    }

    private static void setDepth(int depth) {
        if (depth == DEFAULT_DEPTH) {
            System.clearProperty(JsonConfig.MAX_DIFF_DEPTH);
        } else {
            System.setProperty(JsonConfig.MAX_DIFF_DEPTH, String.valueOf(depth));
        }
    }

    private static JsonPatch diffAndAssertApplies(JsonStructure source, JsonStructure target, int depth) {
        setDepth(depth);
        JsonPatch patch = Json.createDiff(source, target);
        Assertions.assertEquals(target, patch.apply(source),
                "Patch does not turn source into target, depth cap " + depth);
        return patch;
    }

    private static JsonArray numbers(int count, int start) {
        JsonArrayBuilder builder = Json.createArrayBuilder();
        for (int i = 0; i < count; i++) {
            builder.add(start + i);
        }
        return builder.build();
    }

    private static JsonArray array(Object... values) {
        JsonArrayBuilder builder = Json.createArrayBuilder();
        for (Object value : values) {
            if (value == null) {
                builder.addNull();
            } else if (value instanceof JsonValue) {
                builder.add((JsonValue) value);
            } else if (value instanceof Integer) {
                builder.add((Integer) value);
            } else if (value instanceof String) {
                builder.add((String) value);
            } else {
                throw new IllegalArgumentException(String.valueOf(value));
            }
        }
        return builder.build();
    }

    @Test
    void largeDifferentArraysWithDefaultDepth() {
        JsonArray source = numbers(20_000, 0);
        JsonArray target = numbers(20_000, 1_000_000);
        Assertions.assertTimeoutPreemptively(TIMEOUT, () -> {
            JsonPatch patch = diffAndAssertApplies(source, target, DEFAULT_DEPTH);
            // Nothing is common, so replacing the array is the smallest patch
            Assertions.assertEquals(1, patch.toJsonArray().size());
        });
    }

    @Test
    void largeShuffledArraysWithDefaultDepth() {
        Random random = new Random(SEED);
        JsonArrayBuilder source = Json.createArrayBuilder();
        JsonArrayBuilder target = Json.createArrayBuilder();
        for (int i = 0; i < 20_000; i++) {
            source.add(random.nextInt(50_000));
            target.add(random.nextInt(50_000));
        }
        JsonArray sourceArray = source.build();
        JsonArray targetArray = target.build();
        Assertions.assertTimeoutPreemptively(TIMEOUT,
                () -> diffAndAssertApplies(sourceArray, targetArray, DEFAULT_DEPTH));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 1000})
    void largeArraysOfDifferentLengthWithSmallDepth(int depth) {
        JsonArray source = numbers(20_000, 0);
        JsonArray target = numbers(15_000, 5_000);
        Assertions.assertTimeoutPreemptively(TIMEOUT, () -> diffAndAssertApplies(source, target, depth));
    }

    @Test
    void depthCapKeepsCommonPrefixAndSuffix() {
        // Only the changed middle is replaced, the common start and end are kept
        JsonArrayBuilder builder = Json.createArrayBuilder();
        for (int i = 0; i < 1000; i++) {
            builder.add(i >= 490 && i < 510 ? -i : i);
        }
        JsonArray source = numbers(1000, 0);
        JsonArray target = builder.build();
        JsonArray operations = diffAndAssertApplies(source, target, 5).toJsonArray();
        // Only the 20 changed elements are replaced, the 490 before and the 490 after them are kept
        Assertions.assertEquals(20, operations.size());
        for (JsonValue operation : operations) {
            JsonObject object = operation.asJsonObject();
            Assertions.assertEquals("replace", object.getString("op"));
            int index = Integer.parseInt(object.getString("path").substring(1));
            Assertions.assertTrue(index >= 490 && index < 510, "Unexpected operation " + operation);
        }
    }

    @Test
    void depthCapReplacesWholeArrayWhenNoMatchesAreFound() {
        // Nothing is common, so replacing the whole array is the cheapest patch
        JsonArray source = numbers(20, 0);
        JsonArray target = numbers(20, 100);
        JsonPatch patch = diffAndAssertApplies(source, target, 5);
        Assertions.assertEquals(1, patch.toJsonArray().size());
        Assertions.assertEquals("", patch.toJsonArray().getJsonObject(0).getString("path"));
    }

    @Test
    void depthCapDoesNotCopyLargeMatchingElement() {
        char[] chars = new char[100_000];
        Arrays.fill(chars, 'x');
        String shared = new String(chars);
        JsonPatch patch = diffAndAssertApplies(array(shared, 1, 2), array(shared, 3, 4), 0);
        Assertions.assertEquals(Json.createPatchBuilder().replace("/1", 3).replace("/2", 4).build().toJsonArray(),
                patch.toJsonArray());
    }

    @ParameterizedTest
    @CsvSource({"0, 128", "80, 160"})
    void arrayEditBudgetPreservesMatchesAtTheLimit(int depth, int budget) {
        int size = budget + 1;
        JsonArray source = numbers(size, 0);
        JsonArray target = Json.createArrayBuilder(numbers(size, -size)).set(0, 0).build();

        JsonArray operations = diffAndAssertApplies(source, target, depth).toJsonArray();
        Assertions.assertEquals(budget, operations.size());
        Assertions.assertEquals("/1", operations.getJsonObject(0).getString("path"));
    }

    @ParameterizedTest
    @CsvSource({"0, 128", "80, 160"})
    void arrayEditBudgetReplacesWholeArrayDespiteMatchingPrefix(int depth, int budget) {
        int size = budget + 2;
        JsonArray source = numbers(size, 0);
        JsonArray target = Json.createArrayBuilder(numbers(size, -size)).set(0, 0).build();

        assertWholeArrayReplacement(source, target, depth);
    }

    @Test
    void arrayEditBudgetAlsoAppliesToPureAddsAndRemoves() {
        JsonArray empty = array();
        JsonArray atLimit = numbers(2000, 0);
        JsonArray overLimit = numbers(2001, 0);

        Assertions.assertEquals(2000, diffAndAssertApplies(empty, atLimit, DEFAULT_DEPTH).toJsonArray().size());
        Assertions.assertEquals(2000, diffAndAssertApplies(atLimit, empty, DEFAULT_DEPTH).toJsonArray().size());
        assertWholeArrayReplacement(empty, overLimit, DEFAULT_DEPTH);
        assertWholeArrayReplacement(overLimit, empty, DEFAULT_DEPTH);
    }

    @Test
    void exactSearchReachesTwiceDepthBudgetThenReplacesBelowIt() {
        // 80 separated removals and 80 separated additions: equal array sizes, 160 exact hunks at depth 80
        JsonArrayBuilder sourceBuilder = Json.createArrayBuilder();
        JsonArrayBuilder targetBuilder = Json.createArrayBuilder();
        for (int i = 0; i < 80; i++) {
            sourceBuilder.add(-1 - i).add(i);
            targetBuilder.add(i);
        }
        for (int i = 80; i < 160; i++) {
            sourceBuilder.add(i);
            targetBuilder.add(i).add(-1 - i);
        }
        JsonArray source = sourceBuilder.build();
        JsonArray target = targetBuilder.build();

        Assertions.assertEquals(160, diffAndAssertApplies(source, target, 80).toJsonArray().size());
        assertWholeArrayReplacement(source, target, 79);
    }

    @Test
    void nestedValueEditsCountAsOnePositionInContainingArray() {
        JsonArrayBuilder source = Json.createArrayBuilder().add("unchanged");
        JsonArrayBuilder target = Json.createArrayBuilder().add("unchanged");
        for (int i = 0; i < 10; i++) {
            JsonObject first = numberedFields(20, 0);
            JsonObject second = numberedFields(20, 1000 + i * 20);
            source.add(first);
            target.add(second);
        }
        // 10 modified elements <= budget 128 at depth 10, even though inner object diffs emit 200 operations
        JsonArray operations = diffAndAssertApplies(source.build(), target.build(), 10).toJsonArray();
        Assertions.assertEquals(200, operations.size());
        for (JsonValue operation : operations) {
            Assertions.assertNotEquals("", operation.asJsonObject().getString("path"));
            Assertions.assertFalse(isInside(operation, 0), "Matched element at /0 should stay untouched");
        }
    }

    private static JsonObject numberedFields(int count, int valueStart) {
        JsonObjectBuilder builder = Json.createObjectBuilder();
        for (int i = 0; i < count; i++) {
            builder.add("k" + i, valueStart + i);
        }
        return builder.build();
    }

    @Test
    void arrayEditBudgetReplacesOnlyNestedArray() {
        JsonArray changed = numbers(129, 0);
        JsonObject source = Json.createObjectBuilder().add("items", array()).add("other", 42).build();
        JsonObject target = Json.createObjectBuilder(source).add("items", changed).build();

        JsonPatch patch = diffAndAssertApplies(source, target, 0);
        Assertions.assertEquals(Json.createPatchBuilder().replace("/items", changed).build().toJsonArray(),
                patch.toJsonArray());
    }

    private static void assertWholeArrayReplacement(JsonArray source, JsonArray target, int depth) {
        JsonPatch patch = diffAndAssertApplies(source, target, depth);
        Assertions.assertEquals(Json.createPatchBuilder().replace("", target).build().toJsonArray(),
                patch.toJsonArray());
    }

    @Test
    void depthOneFindsMatchingElementsInRotation() {
        JsonPatch patch = diffAndAssertApplies(array(1, 2, 3), array(2, 3, 1), 1);
        Assertions.assertEquals(Json.createPatchBuilder().remove("/0").add("/2", 1).build().toJsonArray(),
                patch.toJsonArray());
    }

    @Test
    void interleavedInsertsAndDeletesInHugeArrays() {
        int size = 100_000;
        JsonArray source = numbers(size, 0);
        JsonArrayBuilder target = Json.createArrayBuilder();
        for (int i = 0; i < size; i++) {
            if (i % 1000 == 0) {
                continue;
            }
            target.add(i % 25_000 == 7 ? -i : i);
            if (i % 1500 == 0) {
                target.add(-i - 1);
            }
        }
        JsonArray targetArray = target.build();
        Assertions.assertTimeoutPreemptively(TIMEOUT, () -> {
            JsonPatch patch = diffAndAssertApplies(source, targetArray, DEFAULT_DEPTH);
            // 100 deletes, 67 inserts and 4 replaces at most
            Assertions.assertTrue(patch.toJsonArray().size() <= 171,
                    "Patch is larger than expected: " + patch.toJsonArray().size());
        });
    }

    @Test
    void manyScatteredEditsInLargeArrays() {
        int size = 20_000;
        JsonArray source = numbers(size, 0);
        JsonArrayBuilder target = Json.createArrayBuilder();
        for (int i = 0; i < size; i++) {
            if (i % 50 == 0) {
                continue;
            }
            target.add(i);
            if (i % 70 == 0) {
                target.add(-i - 1);
            }
        }
        JsonArray targetArray = target.build();
        Assertions.assertTimeoutPreemptively(TIMEOUT, () -> {
            JsonPatch patch = diffAndAssertApplies(source, targetArray, DEFAULT_DEPTH);
            // 400 elements are removed and 228 are added, each operation changes at least one of them
            Assertions.assertTrue(patch.toJsonArray().size() <= 628,
                    "Patch is larger than expected: " + patch.toJsonArray().size());
        });
    }

    @Test
    void nestedArraysAndObjectsApplyAtEveryDepthCap() {
        JsonArrayBuilder source = Json.createArrayBuilder();
        JsonArrayBuilder target = Json.createArrayBuilder();
        Random random = new Random(SEED);
        for (int i = 0; i < 60; i++) {
            source.add(Json.createObjectBuilder()
                    .add("id", i)
                    .add("tags", randomNumbers(random, 100, 30))
                    .add("nested", Json.createObjectBuilder().add("values", randomNumbers(random, 100, 30))));
            target.add(Json.createObjectBuilder()
                    .add("id", i)
                    .add("tags", randomNumbers(random, 100, 30))
                    .add("nested", Json.createObjectBuilder().add("values", randomNumbers(random, 100, 30))));
        }
        source.add(array(1, array(2, 3, 4), array(5)));
        target.add(array(1, array(2, 4, 3), array(5, 6), 7));
        JsonArray sourceArray = source.build();
        JsonArray targetArray = target.build();
        for (int depth : new int[] {DEFAULT_DEPTH, 0, 1, 5, 100, 1_000, 5_000, 20_000}) {
            Assertions.assertTimeoutPreemptively(TIMEOUT, () -> diffAndAssertApplies(sourceArray, targetArray, depth));
        }
    }

    @Test
    void identicalNestedArraysGetIdenticalPatchesAtSmallDepthCap() {
        // Every second element differs, so the search for the inner arrays is long
        JsonArrayBuilder alternating = Json.createArrayBuilder();
        for (int i = 0; i < 200; i++) {
            alternating.add(i % 2 == 0 ? i : -i);
        }
        JsonArray innerSource = numbers(200, 0);
        JsonArray innerTarget = alternating.build();
        JsonArray source = Json.createArrayBuilder().add(innerSource).add(innerSource).build();
        JsonArray target = Json.createArrayBuilder().add(innerTarget).add(innerTarget).build();
        // Caps from 2 on, so the outer search of two elements per side is not cut short and the inner arrays are diffed
        for (int depth : new int[] {2, 3, 5, 50, 1_000}) {
            JsonArray operations = diffAndAssertApplies(source, target, depth).toJsonArray();
            for (JsonValue operation : operations) {
                Assertions.assertTrue(isInside(operation, 0) || isInside(operation, 1),
                        "Unexpected operation " + operation);
            }
            // Both inner arrays get the same patch
            Assertions.assertFalse(relativeOperations(operations, 0).isEmpty());
            Assertions.assertEquals(relativeOperations(operations, 0), relativeOperations(operations, 1),
                    "depth cap " + depth);
        }
    }

    // Operations on the element at index, with the path made relative to that element
    private static List<JsonValue> relativeOperations(JsonArray operations, int index) {
        List<JsonValue> result = new ArrayList<>();
        int prefixLength = String.valueOf(index).length() + 1;
        for (JsonValue operation : operations) {
            if (isInside(operation, index)) {
                JsonObject object = operation.asJsonObject();
                String path = object.getString("path");
                result.add(Json.createObjectBuilder(object).add("path", path.substring(prefixLength)).build());
            }
        }
        return result;
    }

    private static JsonArray randomNumbers(Random random, int count, int bound) {
        JsonArrayBuilder builder = Json.createArrayBuilder();
        for (int i = 0; i < count; i++) {
            builder.add(random.nextInt(bound));
        }
        return builder.build();
    }

    private static boolean isInside(JsonValue operation, int index) {
        String path = operation.asJsonObject().getString("path");
        return path.equals("/" + index) || path.startsWith("/" + index + "/");
    }

    @Test
    void emptyArrays() {
        for (int depth : new int[] {DEFAULT_DEPTH, 0}) {
            Assertions.assertEquals(0, diffAndAssertApplies(array(), array(), depth).toJsonArray().size());
            Assertions.assertEquals(3, diffAndAssertApplies(array(), array(1, 2, 3), depth).toJsonArray().size());
            Assertions.assertEquals(3, diffAndAssertApplies(array(1, 2, 3), array(), depth).toJsonArray().size());
        }
    }

    @Test
    void identicalArraysYieldEmptyPatch() {
        for (int depth : new int[] {DEFAULT_DEPTH, 0}) {
            Assertions.assertEquals(0, diffAndAssertApplies(numbers(1000, 0), numbers(1000, 0), depth)
                    .toJsonArray().size());
        }
    }

    @Test
    void singleElements() {
        for (int depth : new int[] {DEFAULT_DEPTH, 0}) {
            diffAndAssertApplies(array(1), array(1), depth);
            diffAndAssertApplies(array(1), array(2), depth);
            diffAndAssertApplies(array(1), array(2, 1), depth);
            diffAndAssertApplies(array(1), array(1, 2), depth);
            diffAndAssertApplies(array(1, 2), array(2), depth);
            diffAndAssertApplies(array(1, 2), array(1), depth);
            diffAndAssertApplies(array(1), array(2, 1, 3), depth);
        }
    }

    @Test
    void commonPrefixAndSuffixDoNotOverlap() {
        JsonArray shorter = array(0, 0);
        JsonArray longer = array(0, 0, 0);
        for (int depth : new int[] {DEFAULT_DEPTH, 0}) {
            JsonArray add = diffAndAssertApplies(shorter, longer, depth).toJsonArray();
            Assertions.assertEquals(1, add.size());
            Assertions.assertEquals("add", add.getJsonObject(0).getString("op"));

            JsonArray remove = diffAndAssertApplies(longer, shorter, depth).toJsonArray();
            Assertions.assertEquals(1, remove.size());
            Assertions.assertEquals("remove", remove.getJsonObject(0).getString("op"));
        }
    }

    @Test
    void duplicates() {
        for (int depth : new int[] {DEFAULT_DEPTH, 0, 1}) {
            diffAndAssertApplies(array(1, 1, 1, 1), array(1, 1), depth);
            diffAndAssertApplies(array(1, 1), array(1, 1, 1, 1), depth);
            diffAndAssertApplies(array(1, 2, 1, 2, 1), array(2, 1, 2, 1, 2), depth);
            diffAndAssertApplies(array(1, 1, 2, 2, 3, 3), array(3, 3, 2, 2, 1, 1), depth);
            diffAndAssertApplies(array("a", "a", "b"), array("b", "a", "a", "a"), depth);
        }
    }

    @Test
    void arraysOfArraysAndObjects() {
        JsonObject first = Json.createObjectBuilder().add("a", 1).build();
        JsonObject second = Json.createObjectBuilder().add("a", 2).add("b", array(1, 2)).build();
        for (int depth : new int[] {DEFAULT_DEPTH, 0, 1, 20}) {
            diffAndAssertApplies(array(array(1, 2), array(3)), array(array(3), array(1, 2, 4)), depth);
            diffAndAssertApplies(array(array(), array(array(1))), array(array(array(1)), array()), depth);
            diffAndAssertApplies(array(first, second, first), array(second, first, second), depth);
            diffAndAssertApplies(array(first, array(1)), array(array(1, 2), second), depth);
            diffAndAssertApplies(array(first, 1, "x"), array("x", first, 2), depth);
        }
    }

    @Test
    void nulls() {
        for (int depth : new int[] {DEFAULT_DEPTH, 0, 1}) {
            diffAndAssertApplies(array(null, null), array((Object) null), depth);
            diffAndAssertApplies(array(null, 1, null), array(1, null, null, 2), depth);
            diffAndAssertApplies(array(JsonValue.TRUE, JsonValue.NULL), array(JsonValue.NULL, JsonValue.FALSE), depth);
            diffAndAssertApplies(array(null, array()), array(array(), null), depth);
        }
    }

    @Test
    void mixedNumberTypes() {
        JsonArray source = Json.createArrayBuilder()
                .add(1).add(2L).add(1.5).add(new BigDecimal("1.0")).add(new BigInteger("12345678901234567890"))
                .add(new BigDecimal("0.10")).build();
        JsonArray target = Json.createArrayBuilder()
                .add(1L).add(2).add(new BigDecimal("1.5")).add(1.0).add(new BigDecimal("12345678901234567890"))
                .add(0.1).add(3).build();
        for (int depth : new int[] {DEFAULT_DEPTH, 0, 1}) {
            diffAndAssertApplies(source, target, depth);
            diffAndAssertApplies(target, source, depth);
        }
    }

    @Test
    void stringsThatAreEqualButBuiltDifferently() {
        String built = new StringBuilder("ab").append("cd").toString();
        JsonArray source = array("abcd", new String("xyz"), "q");
        JsonArray target = Json.createArrayBuilder().add(built).add(new StringBuilder("xy").append('z').toString())
                .add("q").build();
        for (int depth : new int[] {DEFAULT_DEPTH, 0}) {
            Assertions.assertEquals(0, diffAndAssertApplies(source, target, depth).toJsonArray().size());
        }
    }

    @Test
    void randomizedArraysAreDiffedCorrectly() {
        Random random = new Random(SEED);
        int[] depths = {DEFAULT_DEPTH, 0, 1, 5, 20, 60, 200};
        for (int i = 0; i < 2_500; i++) {
            JsonArray source = randomArray(random);
            JsonArray target = randomArray(random);
            for (int depth : depths) {
                setDepth(depth);
                JsonPatch patch = Json.createDiff(source, target);
                String message = "seed " + SEED + ", iteration " + i + ", depth cap " + depth
                        + ", source " + source + ", target " + target + ", patch " + patch;
                Assertions.assertEquals(target, patch.apply(source), message);
            }
        }
    }

    @Test
    void randomizedScalarArraysApplyWithinLcsBound() {
        Random random = new Random(SEED);
        for (int i = 0; i < 2_000; i++) {
            int[] source = randomInts(random);
            int[] target = randomInts(random);
            JsonArray sourceArray = Json.createArrayBuilder(toList(source)).build();
            JsonArray targetArray = Json.createArrayBuilder(toList(target)).build();
            JsonPatch patch = diffAndAssertApplies(sourceArray, targetArray, DEFAULT_DEPTH);
            int longestCommon = longestCommonSubsequence(source, target);
            int upperBound = source.length + target.length - 2 * longestCommon;
            Assertions.assertTrue(patch.toJsonArray().size() <= upperBound,
                    "seed " + SEED + ", iteration " + i + ", source " + sourceArray + ", target " + targetArray
                            + ", patch " + patch + " is larger than " + upperBound);
        }
    }

    private static int[] randomInts(Random random) {
        int[] values = new int[random.nextInt(25)];
        int alphabet = 2 + random.nextInt(6);
        for (int i = 0; i < values.length; i++) {
            values[i] = random.nextInt(alphabet);
        }
        return values;
    }

    private static List<Integer> toList(int[] values) {
        List<Integer> list = new ArrayList<>();
        for (int value : values) {
            list.add(value);
        }
        return list;
    }

    private static int longestCommonSubsequence(int[] a, int[] b) {
        int[][] c = new int[a.length + 1][b.length + 1];
        for (int i = 1; i <= a.length; i++) {
            for (int j = 1; j <= b.length; j++) {
                c[i][j] = a[i - 1] == b[j - 1] ? c[i - 1][j - 1] + 1 : Math.max(c[i - 1][j], c[i][j - 1]);
            }
        }
        return c[a.length][b.length];
    }

    private static JsonArray randomArray(Random random) {
        int length = random.nextInt(13);
        // A small alphabet makes common elements and duplicates likely
        int alphabet = 1 + random.nextInt(5);
        JsonArrayBuilder builder = Json.createArrayBuilder();
        for (int i = 0; i < length; i++) {
            builder.add(randomValue(random, alphabet));
        }
        return builder.build();
    }

    private static JsonValue randomValue(Random random, int alphabet) {
        int n = random.nextInt(alphabet);
        switch (random.nextInt(8)) {
            case 0:
                return Json.createValue("s" + n);
            case 1:
                return JsonValue.NULL;
            case 2:
                return array(n, random.nextInt(alphabet));
            case 3:
                return Json.createObjectBuilder().add("k", n).add("l", random.nextInt(alphabet)).build();
            case 4:
                return array(array(n), Json.createObjectBuilder().add("k", array(n)).build());
            default:
                return Json.createValue(n);
        }
    }


    @Test
    void replaceAndRemoveAtTheSameIndex() {
        JsonPatch patch = diffAndAssertApplies(array(1, 2, 3), array(4), DEFAULT_DEPTH);
        Assertions.assertEquals(Json.createPatchBuilder().replace("/0", 4).remove("/1").remove("/1").build()
                .toJsonArray(), patch.toJsonArray());
    }

    @Test
    void addThenReplace() {
        JsonPatch patch = diffAndAssertApplies(array(1, 2), array(3, 1, 4), DEFAULT_DEPTH);
        Assertions.assertEquals(Json.createPatchBuilder().add("/0", 3).replace("/2", 4).build().toJsonArray(),
                patch.toJsonArray());
    }

    @Test
    void depthCapSweepAcrossSplit() {
        JsonArray source = numbers(10, 0);
        JsonArrayBuilder targetBuilder = Json.createArrayBuilder().add(10);
        for (int i = 0; i <= 8; i++) {
            targetBuilder.add(i);
        }
        JsonArray target = targetBuilder.add(11).build();
        for (int depth = 0; depth <= 60; depth++) {
            diffAndAssertApplies(source, target, depth);
        }
        JsonPatch patch = diffAndAssertApplies(source, target, DEFAULT_DEPTH);
        Assertions.assertEquals(Json.createPatchBuilder().add("/0", 10).replace("/10", 11).build().toJsonArray(),
                patch.toJsonArray());
    }

    @Test
    void depthCapAppliesToNewProvidersOnly() {
        JsonArray source = numbers(20, 0);
        JsonArray target = numbers(20, 100);
        setDepth(DEFAULT_DEPTH);
        JsonProvider earlyProvider = JsonProvider.provider();
        try {
            setDepth(2);
            Assertions.assertEquals(20, earlyProvider.createDiff(source, target).toJsonArray().size());
            // Depth 2 cannot reach the middle of 40 changed elements, so the whole array is replaced
            JsonPatch patch = JsonProvider.provider().createDiff(source, target);
            Assertions.assertEquals(target, patch.apply(source));
            Assertions.assertEquals(1, patch.toJsonArray().size());
            Assertions.assertEquals("", patch.toJsonArray().getJsonObject(0).getString("path"));
        } finally {
            setDepth(DEFAULT_DEPTH);
        }
    }

    @Test
    void readerFactoryIgnoresDiffDepthInConfigMap() {
        try (JsonReader reader = Json.createReaderFactory(Collections.singletonMap(JsonConfig.MAX_DIFF_DEPTH, "many"))
                .createReader(new StringReader("[1]"))) {
            Assertions.assertEquals(array(1), reader.readArray());
        }
    }

    @Test
    void nonNumericDepthCapIsRejectedLikeOtherLimits() {
        System.setProperty(JsonConfig.MAX_DIFF_DEPTH, "many");
        Throwable thrown = Assertions.assertThrows(Throwable.class, () -> Json.createDiff(array(1), array(2)));
        Throwable cause = thrown;
        while (cause != null && !(cause instanceof JsonException)) {
            cause = cause.getCause();
        }
        Assertions.assertNotNull(cause, "No JsonException in " + thrown);
        Assertions.assertEquals("Value of " + JsonConfig.MAX_DIFF_DEPTH + " property is not a number",
                cause.getMessage());
    }

    @Test
    void negativeDepthCapIsNotRejectedAndActsAsZero() {
        JsonArray source = numbers(50, 0);
        JsonArray target = numbers(50, 25);
        diffAndAssertApplies(source, target, -5);
        Assertions.assertEquals(diffAndAssertApplies(source, target, 0), diffAndAssertApplies(source, target, -5));
    }
}
