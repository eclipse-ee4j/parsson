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

package org.eclipse.parsson;

import java.util.Random;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Tests the alignment of arrays directly, in particular its minimality.
 */
public class ArrayAlignmentTest {

    // Fixed, so that a failure of the randomized test can be reproduced
    private static final long SEED = 20260326L;

    @Test
    void randomizedScalarArraysAreAlignedMinimallyWithoutDepthCap() {
        Random random = new Random(SEED);
        for (int i = 0; i < 5_000; i++) {
            int[] source = randomInts(random);
            int[] target = randomInts(random);
            JsonArray sourceArray = toArray(source);
            JsonArray targetArray = toArray(target);
            String message = "seed " + SEED + ", iteration " + i + ", source " + sourceArray + ", target " + targetArray;

            ArrayAlignment alignment = ArrayAlignment.align(sourceArray, targetArray, Integer.MAX_VALUE);

            Assertions.assertFalse(alignment.isApproximate(), message);
            int longestCommon = longestCommonSubsequence(source, target);
            int sourceHunks = 0;
            int targetHunks = 0;
            int sourceNext = 0;
            int targetNext = 0;
            for (ArrayAlignment.Hunk hunk : alignment.hunks()) {
                Assertions.assertTrue(hunk.isSearched(), message);
                int sourceStart = hunk.sourceStart();
                int targetStart = hunk.targetStart();
                // What lies between the hunks is a run of equal elements
                Assertions.assertEquals(sourceStart - sourceNext, targetStart - targetNext, message);
                for (int k = 0; k < sourceStart - sourceNext; k++) {
                    Assertions.assertEquals(source[sourceNext + k], target[targetNext + k], message);
                }
                Assertions.assertTrue(hunk.sourceLength() + hunk.targetLength() > 0, message);
                sourceHunks += hunk.sourceLength();
                targetHunks += hunk.targetLength();
                sourceNext = sourceStart + hunk.sourceLength();
                targetNext = targetStart + hunk.targetLength();
            }
            Assertions.assertEquals(source.length - sourceNext, target.length - targetNext, message);
            for (int k = 0; k < source.length - sourceNext; k++) {
                Assertions.assertEquals(source[sourceNext + k], target[targetNext + k], message);
            }
            Assertions.assertEquals(source.length - longestCommon, sourceHunks, message);
            Assertions.assertEquals(target.length - longestCommon, targetHunks, message);
        }
    }

    @Test
    void randomizedScalarArraysStayMinimalUpToTwiceTheDepthCap() {
        Random random = new Random(SEED);
        for (int i = 0; i < 5_000; i++) {
            int[] source = randomInts(random);
            int[] target = randomInts(random);
            int depthCap = 1 + random.nextInt(6);
            int changes = source.length + target.length - 2 * longestCommonSubsequence(source, target);
            // The middle of an optimal path is found within the cap when there are at most 2 * cap changes.
            if (changes > 2 * depthCap) {
                continue;
            }
            JsonArray sourceArray = toArray(source);
            JsonArray targetArray = toArray(target);
            String message = "seed " + SEED + ", iteration " + i + ", depth cap " + depthCap
                    + ", source " + sourceArray + ", target " + targetArray;

            ArrayAlignment alignment = ArrayAlignment.align(sourceArray, targetArray, depthCap);

            Assertions.assertFalse(alignment.isApproximate(), message);
            int hunkChanges = 0;
            for (ArrayAlignment.Hunk hunk : alignment.hunks()) {
                hunkChanges += hunk.sourceLength() + hunk.targetLength();
            }
            Assertions.assertEquals(changes, hunkChanges, message);
        }
    }

    @Test
    void exactAlignmentsNeverExceedTwiceDepthCapOrLengthDifference() {
        Random random = new Random(SEED);
        int[] depths = {0, 1, 2, 3, 5, 10};
        for (int i = 0; i < 5_000; i++) {
            int[] source = randomInts(random);
            int[] target = randomInts(random);
            JsonArray sourceArray = toArray(source);
            JsonArray targetArray = toArray(target);
            for (int depthCap : depths) {
                ArrayAlignment alignment = ArrayAlignment.align(sourceArray, targetArray, depthCap);
                if (alignment.isApproximate()) {
                    continue;
                }
                int editedPositions = 0;
                for (ArrayAlignment.Hunk hunk : alignment.hunks()) {
                    Assertions.assertTrue(hunk.isSearched());
                    editedPositions += Math.max(hunk.sourceLength(), hunk.targetLength());
                }
                int maxExactEdits = Math.max(Math.abs(source.length - target.length), 2 * depthCap);
                Assertions.assertTrue(editedPositions <= maxExactEdits,
                        "seed " + SEED + ", iteration " + i + ", depth cap " + depthCap
                                + ", editedPositions " + editedPositions + " > " + maxExactEdits);
            }
        }
    }

    @Test
    void zeroDepthCapYieldsUnsearchedHunk() {
        JsonArray source = toArray(new int[] {1, 2, 3, 4, 5, 6});
        JsonArray target = toArray(new int[] {1, 7, 3, 8, 8, 6});
        ArrayAlignment alignment = ArrayAlignment.align(source, target, 0);
        Assertions.assertTrue(alignment.isApproximate());
        Assertions.assertEquals(1, alignment.hunks().size());
        ArrayAlignment.Hunk hunk = alignment.hunks().get(0);
        Assertions.assertFalse(hunk.isSearched());
        // Common prefix and suffix are still left out
        Assertions.assertEquals(1, hunk.sourceStart());
        Assertions.assertEquals(4, hunk.sourceLength());
        Assertions.assertEquals(4, hunk.targetLength());
    }

    private static int[] randomInts(Random random) {
        int[] values = new int[random.nextInt(25)];
        int alphabet = 2 + random.nextInt(6);
        for (int i = 0; i < values.length; i++) {
            values[i] = random.nextInt(alphabet);
        }
        return values;
    }

    private static JsonArray toArray(int[] values) {
        JsonArrayBuilder builder = Json.createArrayBuilder();
        for (int value : values) {
            builder.add(value);
        }
        return builder.build();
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
}
