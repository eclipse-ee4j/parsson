/*
 * Copyright (c) 2020, 2026 Oracle and/or its affiliates. All rights reserved.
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

package org.eclipse.parsson.api;

/**
 * Configuration property names supported by Eclipse Parsson.
 */
public interface JsonConfig {

    /**
     * Configuration property to limit maximum absolute value of BigInteger scale.
     * This property limits maximum absolute value of scale to be allowed
     * in {@link jakarta.json.JsonNumber#bigIntegerValue()}
     * and {@link jakarta.json.JsonNumber#bigIntegerValueExact()} implemented methods.
     * Default value is set to {@code 100000}.
     */
    String MAX_BIGINTEGER_SCALE = "org.eclipse.parsson.maxBigIntegerScale";

    /**
     * Configuration property to limit maximum value of BigDecimal length when being parsed.
     * This property limits maximum number of characters of BigDecimal source being parsed.
     * Default value is set to {@code 1100}.
     */
    String MAX_BIGDECIMAL_LEN = "org.eclipse.parsson.maxBigDecimalLength";

    /**
     * Configuration property to limit maximum level of nesting when being parsing JSON string.
     * Default value is set to {@code 1000}.
     */
    String MAX_DEPTH = "org.eclipse.parsson.maxDepth";

    /**
     * Configuration property to limit the total number of characters consumed during parsing
     * of a single JSON document.
     * <p>
     * This property limits all characters consumed by the tokenizer during parsing,
     * including whitespace, structural characters, object member names, string values,
     * number lexemes, and literal keywords.
     * <p>
     * <b>Important:</b> This limit represents the number of characters the parser must
     * consume to complete parsing, which is higher than the literal JSON
     * source length.
     * <p>
     * Default value is set to {@code 15000000} (15 million characters).
     */
    String MAX_PARSING_LIMIT = "org.eclipse.parsson.maxParsingLimit";

    /**
     * Limits how far {@code createDiff} searches for matching array elements.
     * The search tries to keep as many elements unchanged and in the same order as possible.
     * This does not necessarily produce the fewest patch operations.
     * <p>
     * If the search reaches the limit before it finishes, the patch still transforms the source into the
     * target, but it may change elements that a longer search would have kept.
     * <p>
     * The search considers up to and including that many insertions and deletions from each end of a
     * changed range. A value of zero skips the search beyond the common prefix and suffix. If the depth
     * limit stops the search and no matching elements were found, the patch can replace the whole array.
     * To limit the cost of applying individual array edits, the patch replaces the whole array if the
     * number of element positions to edit exceeds twice the configured depth or 128, whichever is greater.
     * Edits inside a nested value count as one position in the containing array.
     * <p>
     * Like the other {@code MAX_*} limits, the value is read when the {@code JsonProvider} is created,
     * so a provider created earlier keeps its value.
     * <p>
     * This property applies to {@code createDiff} only. Because {@code createDiff} takes no
     * configuration map, it is read from the system property of the same name.
     * <p>
     * A negative value is treated as zero. The output of array diffs may differ from earlier versions.
     * <p>
     * Default value is set to {@code 1000}.
     */
    String MAX_DIFF_DEPTH = "org.eclipse.parsson.maxDiffDepth";

    /**
     * Configuration property to reject duplicate keys.
     * The value of the property could be anything.
     *
     * @deprecated in favor of {@link jakarta.json.JsonConfig#KEY_STRATEGY}
     */
    @Deprecated
    String REJECT_DUPLICATE_KEYS = "org.eclipse.parsson.rejectDuplicateKeys";

}
