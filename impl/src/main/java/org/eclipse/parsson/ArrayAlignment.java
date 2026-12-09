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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

import jakarta.json.JsonArray;

/**
 * Aligns two JSON arrays for {@code JsonPatch} diff generation.
 * <p>
 * The result is an ordered list of <em>hunks</em>. Each hunk pairs a source range with a target range
 * and describes where the patch can replace, add, or remove elements. Matching elements
 * separate adjacent hunks and are left untouched.
 * <p>
 * The alignment uses the linear-space variant of Myers' algorithm with an explicit stack of sub-problems.
 * Search depth counts insertions and deletions from each end of a sub-problem. If the depth limit
 * stops the search before it finds a split, the remaining ranges become part of a hunk. The resulting
 * alignment may leave fewer elements matched than a complete search would.
 *
 * @see <a href="http://www.xmailserver.org/diff2.pdf">An O(ND) Difference Algorithm and Its Variations</a>
 *      by E. Myers
 */
final class ArrayAlignment {

    /**
     * Aligns the arrays.
     *
     * @param source the source array
     * @param target the target array
     * @param maxDepth the search depth limit; negative values are treated as zero
     * @return the alignment
     */
    static ArrayAlignment align(JsonArray source, JsonArray target, int maxDepth) {
        ArrayAlignment alignment = new ArrayAlignment(source, target, maxDepth);
        alignment.alignAll();
        return alignment;
    }

    private ArrayAlignment(JsonArray source, JsonArray target, int maxDepth) {
        this.source = source;
        this.target = target;
        this.maxDepth = Math.max(0, maxDepth);
    }

    /**
     * Outcome of searching a sub-problem for a split point.
     */
    private enum SearchResult {
        /**
         * The search found a split point and pushed both smaller sub-problems onto the stack.
         */
        SPLIT,
        /**
         * The search finished without a usable split point. A split at either endpoint would leave
         * one sub-problem unchanged.
         */
        NO_SPLIT,
        /**
         * The depth limit stopped the search before it found a split point.
         */
        TOO_DEEP
    }

    /**
     * Converts offsets within a sub-problem to array indices. Forward offsets count from the start
     * of each range, and reverse offsets count backward from the last element.
     */
    private enum Direction {
        FORWARD {
            @Override
            int sourceIndex(SubProblem p, int x) {
                return p.sourceStart + x;
            }

            @Override
            int targetIndex(SubProblem p, int y) {
                return p.targetStart + y;
            }
        }, REVERSE {
            @Override
            int sourceIndex(SubProblem p, int x) {
                return p.sourceEnd - 1 - x;
            }

            @Override
            int targetIndex(SubProblem p, int y) {
                return p.targetEnd - 1 - y;
            }
        };

        abstract int sourceIndex(SubProblem p, int x);

        abstract int targetIndex(SubProblem p, int y);
    }

    /**
     * A pair of source and target ranges still to be aligned. Trimming a common prefix or suffix
     * updates the bounds in place.
     */
    private static final class SubProblem {
        int sourceStart;
        int sourceEnd;
        int targetStart;
        int targetEnd;

        SubProblem(int sourceStart, int sourceEnd, int targetStart, int targetEnd) {
            this.sourceStart = sourceStart;
            this.sourceEnd = sourceEnd;
            this.targetStart = targetStart;
            this.targetEnd = targetEnd;
        }

        void trim(int prefix, int suffix) {
            sourceStart += prefix;
            targetStart += prefix;
            sourceEnd -= suffix;
            targetEnd -= suffix;
        }

        int sourceLength() {
            return sourceEnd - sourceStart;
        }

        int targetLength() {
            return targetEnd - targetStart;
        }

        boolean containsSource(int index) {
            return index >= sourceStart && index < sourceEnd;
        }

        boolean containsTarget(int index) {
            return index >= targetStart && index < targetEnd;
        }

        public boolean targetEmpty() {
            return targetLength() == 0;
        }

        public boolean sourceEmpty() {
            return sourceLength() == 0;
        }
    }

    /**
     * A pair of source and target ranges between matching elements or at the ends of the arrays.
     * Either range may be empty.
     */
    static final class Hunk {
        private final int sourceStart;
        private final int targetStart;
        private int sourceLength;
        private int targetLength;
        private boolean searched;

        Hunk(int sourceStart, int targetStart, int sourceLength, int targetLength, boolean searched) {
            this.sourceStart = sourceStart;
            this.targetStart = targetStart;
            this.sourceLength = sourceLength;
            this.targetLength = targetLength;
            this.searched = searched;
        }

        int sourceStart() {
            return sourceStart;
        }

        int targetStart() {
            return targetStart;
        }

        int sourceLength() {
            return sourceLength;
        }

        int targetLength() {
            return targetLength;
        }

        /**
         * Returns {@code false} if the depth limit stopped a search in any part of this hunk.
         * Such a hunk may still contain matching elements.
         */
        boolean isSearched() {
            return searched;
        }

        private void append(int sourceCount, int targetCount, boolean searched) {
            sourceLength += sourceCount;
            targetLength += targetCount;
            this.searched &= searched;
        }
    }

    // Stack marker for a matched suffix. It separates hunks and is not itself a range to align.
    private static final SubProblem MATCHED_SUFFIX = new SubProblem(0, 0, 0, 0);

    // Marks a diagonal the search has not reached.
    private static final int UNVISITED = -1;

    private final JsonArray source;
    private final JsonArray target;
    private final int maxDepth;

    private final List<Hunk> hunks = new ArrayList<>();
    private boolean approximate;
    // True if the next change can extend the last hunk. A matching prefix or suffix closes it.
    private boolean lastHunkOpen;

    private final Deque<SubProblem> stack = new ArrayDeque<>();

    // Reused across sub-problems to avoid allocating new search buffers for every split.
    private Search forward;
    private Search reverse;


    /**
     * Returns the hunks in array order.
     */
    List<Hunk> hunks() {
        return Collections.unmodifiableList(hunks);
    }

    /**
     * Returns whether the maximum depth stopped a search before the alignment was complete.
     */
    boolean isApproximate() {
        return approximate;
    }

    /**
     * Returns whether the elements at the given indices are equal, or {@code false} if either index
     * is outside its range. Comparing hash codes first can avoid a deep equality check.
     */
    private boolean elementsEqual(SubProblem p, int sourceIndex, int targetIndex) {
        return p.containsSource(sourceIndex) && p.containsTarget(targetIndex)
                && source.get(sourceIndex).hashCode() == target.get(targetIndex).hashCode()
                && source.get(sourceIndex).equals(target.get(targetIndex));
    }

    private void alignAll() {
        stack.push(new SubProblem(0, source.size(), 0, target.size()));
        while (!stack.isEmpty()) {
            SubProblem problem = stack.pop();
            if (problem == MATCHED_SUFFIX) {
                lastHunkOpen = false;
                continue;
            }

            int prefix = commonPrefix(problem);
            int suffix = commonSuffix(problem, prefix);
            if (prefix > 0) {
                // The matched prefix separates the previous hunk from any changes in this sub-problem.
                lastHunkOpen = false;
            }
            problem.trim(prefix, suffix);

            if (suffix > 0) {
                // Process the ranges before the suffix first, then close the hunk at the suffix.
                stack.push(MATCHED_SUFFIX);
            }

            int sourceLength = problem.sourceLength();
            int targetLength = problem.targetLength();
            if (problem.sourceEmpty() && problem.targetEmpty()) {
                continue;
            }
            if (problem.sourceEmpty() || problem.targetEmpty()) {
                addHunk(problem.sourceStart, problem.targetStart, sourceLength, targetLength, true);
                continue;
            }
            SearchResult result = search(problem);
            switch (result) {
                case SPLIT:
                    break;
                case NO_SPLIT:
                    addHunk(problem.sourceStart, problem.targetStart, sourceLength, targetLength, true);
                    break;
                case TOO_DEEP:
                    addHunk(problem.sourceStart, problem.targetStart, sourceLength, targetLength, false);
                    break;
                default:
                    throw new IllegalStateException("Unknown search result: " + result);
            }
        }
    }

    private int commonPrefix(SubProblem p) {
        return commonLength(p, Direction.FORWARD, Math.min(p.sourceLength(), p.targetLength()));
    }

    private int commonLength(SubProblem p, Direction d, int limit) {
        int length = 0;
        while (length < limit && elementsEqual(p, d.sourceIndex(p, length), d.targetIndex(p, length))) {
            length++;
        }
        return length;
    }

    // Exclude elements already matched by the prefix.
    private int commonSuffix(SubProblem p, int prefix) {
        return commonLength(p, Direction.REVERSE, Math.min(p.sourceLength(), p.targetLength()) - prefix);
    }

    private SearchResult search(SubProblem p) {
        if (maxDepth == 0) {
            return SearchResult.TOO_DEEP;
        }
        int sourceLength = p.sourceLength();
        int targetLength = p.targetLength();
        int maxD = (sourceLength + targetLength + 1) / 2;
        int limit = Math.min(maxD, maxDepth);
        int offset = limit;
        if (forward == null) {
            forward = new Search(Direction.FORWARD);
            reverse = new Search(Direction.REVERSE);
            forward.opposite = reverse;
            reverse.opposite = forward;
        }
        int delta = sourceLength - targetLength;
        forward.reset(offset, delta);
        reverse.reset(offset, delta);
        for (int d = 0; d <= limit; d++) {
            if (forward.extend(p, d)) {
                return split(p, forward.splitSource, forward.splitTarget);
            }
            if (reverse.extend(p, d)) {
                return split(p, reverse.splitSource, reverse.splitTarget);
            }
        }
        return limit < maxD ? SearchResult.TOO_DEEP : SearchResult.NO_SPLIT;
    }

    private SearchResult split(SubProblem p, int x, int y) {
        // A split at either endpoint would put the same sub-problem back on the stack.
        boolean atStart = x == p.sourceStart && y == p.targetStart;
        boolean atEnd = x == p.sourceEnd && y == p.targetEnd;
        if (atStart || atEnd) {
            return SearchResult.NO_SPLIT;
        }
        stack.push(new SubProblem(x, p.sourceEnd, y, p.targetEnd));
        stack.push(new SubProblem(p.sourceStart, x, p.targetStart, y));
        return SearchResult.SPLIT;
    }

    private void addHunk(int sourceStart, int targetStart, int sourceLength, int targetLength, boolean searched) {
        approximate |= !searched;
        if (lastHunkOpen) {
            hunks.get(hunks.size() - 1).append(sourceLength, targetLength, searched);
            return;
        }
        hunks.add(new Hunk(sourceStart, targetStart, sourceLength, targetLength, searched));
        lastHunkOpen = true;
    }

    /**
     * Tracks the furthest point reached on each diagonal in one search direction.
     * A diagonal is identified by the difference between the source and target offsets ({@code x - y}).
     */
    private final class Search {
        private final Direction direction;
        // Furthest source offset reached on each diagonal, stored at offset + diagonal.
        private int[] furthest = new int[0];
        private Search opposite;
        private int offset;
        private int activeLength;
        private int delta;
        private boolean checksOverlap;
        // Adjust the diagonal bounds when a path runs past the end of the source or target range.
        private int clipStart;
        private int clipEnd;
        // Absolute array indices of the split point, valid when extend returns true.
        private int splitSource;
        private int splitTarget;

        Search(Direction direction) {
            this.direction = direction;
        }

        void reset(int offset, int delta) {
            activeLength = 2 * offset + 2;
            if (furthest.length < activeLength) {
                furthest = new int[activeLength];
            }
            this.offset = offset;
            this.delta = delta;
            // Check for overlap after the forward pass for odd delta and after the reverse pass for even delta.
            boolean overlapInForwardPass = (delta % 2) != 0;
            this.checksOverlap = (direction == Direction.FORWARD) == overlapInForwardPass;
            Arrays.fill(furthest, 0, activeLength, UNVISITED);
            // Seed the frontier so the first pass starts at (0, 0).
            furthest[offset + 1] = 0;
            clipStart = 0;
            clipEnd = 0;
        }

        /**
         * Extends the paths at search depth {@code d}.
         *
         * @return whether this pass found an overlap with the opposite search
         */
        private boolean extend(SubProblem p, int d) {
            for (int k = -d + clipStart; k <= d - clipEnd; k += 2) {
                if (extendDiagonal(p, d, k)) {
                    return true;
                }
            }
            return false;
        }

        private boolean extendDiagonal(SubProblem p, int d, int k) {
            int kOffset = offset + k;
            boolean down = k == -d || (k != d && furthest[kOffset - 1] < furthest[kOffset + 1]);
            int x = down ? furthest[kOffset + 1] : furthest[kOffset - 1] + 1;
            x += snake(p, x, x - k);
            int y = x - k;
            furthest[kOffset] = x;
            if (x > p.sourceLength()) {
                clipEnd += 2;
            } else if (y > p.targetLength()) {
                clipStart += 2;
            } else if (checksOverlap && opposite.reaches(delta - k)) {
                int oppositeX = opposite.furthest[offset + delta - k];
                if (x + oppositeX >= p.sourceLength()) {
                    if (direction == Direction.FORWARD) {
                        meet(p, x, k);
                    } else {
                        meet(p, oppositeX, delta - k);
                    }
                    return true;
                }
            }
            return false;
        }

        /**
         * Counts consecutive matching pairs starting at offsets {@code x} and {@code y}
         * in this search direction.
         *
         * @return the number of matching pairs
         */
        private int snake(SubProblem p, int x, int y) {
            int steps = 0;
            while (elementsEqual(p, direction.sourceIndex(p, x + steps), direction.targetIndex(p, y + steps))) {
                steps++;
            }
            return steps;
        }

        private boolean reaches(int diagonal) {
            // Entries beyond activeLength may still hold values from a larger sub-problem.
            int index = offset + diagonal;
            return index >= 0 && index < activeLength && furthest[index] != UNVISITED;
        }

        private void meet(SubProblem p, int forwardX, int forwardDiagonal) {
            splitSource = p.sourceStart + forwardX;
            splitTarget = p.targetStart + forwardX - forwardDiagonal;
        }
    }
}
