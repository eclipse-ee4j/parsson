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

import java.io.Reader;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

import jakarta.json.Json;
import jakarta.json.JsonException;
import jakarta.json.JsonReader;
import jakarta.json.stream.JsonParser;

import org.eclipse.parsson.api.JsonConfig;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Verifies how the parsing limit counts characters: every character consumed
 * by the tokenizer, including whitespace between tokens, counts once.
 */
public class JsonDocumentParseCountTest {

    // Helper method to repeat a string (Java 9 API compatible)
    private static String repeat(String str, int count) {
        StringBuilder sb = new StringBuilder(str.length() * count);
        for (int i = 0; i < count; i++) {
            sb.append(str);
        }
        return sb.toString();
    }

    @Test
    void testExactLimitWithMixedWhitespace() {
        // Parser (next/hasNext) needs one extra character to see the end of
        // the document, JsonReader stops after the value
        assertExactLimit("[ 1 ,\t\"a\\n\", 2\r\n]", 19, 19);
        assertExactLimit("[\r\n\t 1 \r\t\n ]", 13, 13);
        assertExactLimit("[1,\r\n 2\r\n]\r\n", 14, 12);
        assertExactLimit("{\"a\" :\t1 ,\r \"b\":\n[ true ,null ] }  \r\n", 38, 34);
        assertExactLimit(" \t\r\n [ 1 ]\n\r", 13, 11);
        // CR is the last character of the first 4096-character chunk, LF starts the next one
        assertExactLimit("[1," + repeat(" ", 4092) + "\r\n2]", 4101, 4101);
    }

    @Test
    void testEndlessWhitespaceAfterPrefixExceedsLimit() {
        String[] prefixes = {"[", "[1", "{\"a\"", "{\"a\":"};
        for (String prefix : prefixes) {
            Map<String, Object> config = new HashMap<>();
            config.put(JsonConfig.MAX_PARSING_LIMIT, 100);
            JsonException e = Assertions.assertThrows(JsonException.class, () -> {
                try (JsonParser parser = Json.createParserFactory(config)
                        .createParser(new EndlessWhitespaceReader(prefix))) {
                    while (parser.hasNext()) {
                        parser.next();
                    }
                }
            }, prefix);
            Assertions.assertEquals(JsonException.class, e.getClass(), prefix);
            Assertions.assertTrue(e.getMessage().contains("100"), prefix + ": " + e.getMessage());
        }
    }

    private static void assertExactLimit(String json, int parserLimit, int readerLimit) {
        assertExactLimit(json, false, parserLimit);
        assertExactLimit(json, true, readerLimit);
    }

    private static void assertExactLimit(String json, boolean reader, int exact) {
        Assertions.assertTrue(parses(json, reader, exact), "limit " + exact + " reader " + reader + ": " + json);
        Assertions.assertFalse(parses(json, reader, exact - 1), "limit " + (exact - 1) + " reader " + reader + ": " + json);
    }

    // All documents are valid, so a JsonException here is the limit being exceeded
    private static boolean parses(String json, boolean reader, int limit) {
        Map<String, Object> config = new HashMap<>();
        config.put(JsonConfig.MAX_PARSING_LIMIT, limit);
        try {
            if (reader) {
                try (JsonReader jsonReader = Json.createReaderFactory(config).createReader(new StringReader(json))) {
                    jsonReader.readValue();
                }
            } else {
                try (JsonParser parser = Json.createParserFactory(config).createParser(new StringReader(json))) {
                    while (parser.hasNext()) {
                        parser.next();
                    }
                }
            }
            return true;
        } catch (JsonException e) {
            return false;
        }
    }

    private static final class EndlessWhitespaceReader extends Reader {
        private final String prefix;
        private int pos;

        EndlessWhitespaceReader(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public int read(char[] cbuf, int off, int len) {
            for (int i = 0; i < len; i++) {
                cbuf[off + i] = pos < prefix.length() ? prefix.charAt(pos) : ' ';
                pos++;
            }
            return len;
        }

        @Override
        public void close() {
        }
    }
}
