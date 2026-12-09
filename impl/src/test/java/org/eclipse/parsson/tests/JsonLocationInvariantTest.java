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
import java.util.NoSuchElementException;

import jakarta.json.Json;
import jakarta.json.JsonReader;
import jakarta.json.stream.JsonLocation;
import jakarta.json.stream.JsonParser;
import jakarta.json.stream.JsonParsingException;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Checks line, column and stream offset of JsonParsingException and
 * JsonParser locations, including errors at the end of input.
 */
public class JsonLocationInvariantTest {

    private static final int[] CHUNK_SIZES = {1, 3, 4096};

    private static final String[] STRUCTURED_DOCUMENTS = {
        "{\"a\":[1,-2.5e+3,\"x\\u0041\\n\",true,false,null],\"b\":{}}",
        "{\r\n\"a\" : [ 1 ,\r\n 2 ],\r\"b\": {}\n}\r\n",
        "[1,\r\n2,\r3]\r\n",
        "\"abc\"",
        "-1.5e3",
        "[\"a\\u0041\"]",
        "tru",
        "[1,\r"
    };

    @Test
    void everyPrefixOfStructuredDocumentsHasPositiveLocations() {
        for (String document : STRUCTURED_DOCUMENTS) {
            for (int length = 0; length <= document.length(); length++) {
                assertLocationInvariants(document.substring(0, length));
            }
        }
    }

    @Test
    void prefixesAroundBufferBoundaryHavePositiveLocations() {
        String document = "[" + spaces(4094) + "1,\r\n2]";
        for (int length = 4090; length <= document.length(); length++) {
            assertLocationInvariants(document.substring(0, length));
        }
    }

    @Test
    void errorAtEndOfInputIsAfterLastConsumedChar() {
        assertErrorLocation("", "1:1:0");
        assertErrorLocation("[", "1:2:1");
        assertErrorLocation("[1", "1:3:2");
        assertErrorLocation("[1,\r", "2:1:4");
        assertErrorLocation("[1,\r\n", "2:1:5");
        assertErrorLocation("\n", "2:1:1");
        assertErrorLocation("\r", "2:1:1");
        assertErrorLocation("[\r", "2:1:2");
        assertErrorLocation("[[]\n", "2:1:4");
        assertErrorLocation("[" + spaces(300), "1:302:301");
        assertErrorLocation("[" + spaces(4093) + "1,", "1:4097:4096");
        assertErrorLocation("[" + repeat("1,", 149) + "1", "1:301:300");
    }

    @Test
    void errorOnTokenKeepsTokenLocation() {
        assertErrorLocation("[x", "1:2:1");
        assertErrorLocation("[]1", "1:3:2");
        assertErrorLocation("\n x", "2:2:2");
    }

    @Test
    void endLocationOfCompleteDocumentIsAfterLastConsumedChar() {
        assertEndLocation("1", "1:2:1");
        assertEndLocation("[]", "1:3:2");
        assertEndLocation("1\r", "2:1:2");
    }

    @Test
    void readerErrorOnCompleteValueKeepsLastCharLocation() {
        for (int chunkSize : CHUNK_SIZES) {
            try (JsonReader reader = Json.createReader(chunkedReader("1", chunkSize))) {
                reader.readObject();
                Assertions.fail("expected JsonParsingException");
            } catch (JsonParsingException e) {
                Assertions.assertEquals("1:1:0", format(e.getLocation()), "chunk size " + chunkSize);
            }
        }
    }

    private static void assertErrorLocation(String document, String expected) {
        for (int chunkSize : CHUNK_SIZES) {
            for (boolean useHasNext : new boolean[]{true, false}) {
                JsonLocation location = errorLocation(document, chunkSize, useHasNext);
                Assertions.assertNotNull(location, "no error for " + show(document));
                Assertions.assertEquals(expected, format(location),
                        show(document) + " chunk size " + chunkSize + " hasNext=" + useHasNext);
            }
        }
    }

    private static void assertEndLocation(String document, String expected) {
        for (int chunkSize : CHUNK_SIZES) {
            try (JsonParser parser = Json.createParser(chunkedReader(document, chunkSize))) {
                while (parser.hasNext()) {
                    parser.next();
                }
                Assertions.assertEquals(expected, format(parser.getLocation()),
                        show(document) + " chunk size " + chunkSize);
            }
        }
    }

    private static void assertLocationInvariants(String document) {
        for (int chunkSize : CHUNK_SIZES) {
            JsonLocation withHasNext = errorLocation(document, chunkSize, true);
            JsonLocation withNext = errorLocation(document, chunkSize, false);
            if (withHasNext == null) {
                Assertions.assertNull(withNext, show(document));
                continue;
            }
            Assertions.assertNotNull(withNext, show(document));
            Assertions.assertEquals(format(withHasNext), format(withNext), show(document));
            String context = show(document) + " chunk size " + chunkSize + ": " + format(withHasNext);
            Assertions.assertTrue(withHasNext.getLineNumber() >= 1, context);
            Assertions.assertTrue(withHasNext.getColumnNumber() >= 1, context);
            Assertions.assertTrue(withHasNext.getStreamOffset() >= 0, context);
            Assertions.assertTrue(withHasNext.getStreamOffset() <= document.length(), context);
            if (withHasNext.getStreamOffset() == document.length()) {
                Assertions.assertEquals(endPosition(document),
                        withHasNext.getLineNumber() + ":" + withHasNext.getColumnNumber(), context);
            }
        }
    }

    // Returns the location of the parsing error, or null if the document is accepted.
    // Every parser location reported along the way must be positive.
    private static JsonLocation errorLocation(String document, int chunkSize, boolean useHasNext) {
        try (JsonParser parser = Json.createParser(chunkedReader(document, chunkSize))) {
            while (!useHasNext || parser.hasNext()) {
                parser.next();
                JsonLocation location = parser.getLocation();
                Assertions.assertTrue(location.getLineNumber() >= 1 && location.getColumnNumber() >= 1,
                        show(document) + " parser location " + format(location));
            }
        } catch (JsonParsingException e) {
            return e.getLocation();
        } catch (NoSuchElementException e) {
            return null;
        }
        return null;
    }

    // Returns at most chunkSize chars per read
    private static Reader chunkedReader(String document, int chunkSize) {
        return new Reader() {
            private int pos;

            @Override
            public int read(char[] cbuf, int off, int len) {
                if (pos >= document.length()) {
                    return -1;
                }
                int n = Math.min(Math.min(len, chunkSize), document.length() - pos);
                document.getChars(pos, pos + n, cbuf, off);
                pos += n;
                return n;
            }

            @Override
            public void close() {
            }
        };
    }

    // Line and column just after the last char of the document
    private static String endPosition(String document) {
        int line = 1;
        int column = 1;
        for (int i = 0; i < document.length(); i++) {
            char ch = document.charAt(i);
            if (ch == '\r' && !(i + 1 < document.length() && document.charAt(i + 1) == '\n')) {
                line++;
                column = 1;
            } else if (ch == '\n') {
                line++;
                column = 1;
            } else if (ch != '\r') {
                column++;
            }
        }
        return line + ":" + column;
    }

    private static String format(JsonLocation location) {
        return location.getLineNumber() + ":" + location.getColumnNumber() + ":" + location.getStreamOffset();
    }

    private static String show(String document) {
        if (document.length() > 40) {
            return "document of length " + document.length();
        }
        return "\"" + document.replace("\r", "\\r").replace("\n", "\\n") + "\"";
    }

    // Helper methods to build long documents (Java 9 API compatible)
    private static String spaces(int count) {
        return repeat(" ", count);
    }

    private static String repeat(String str, int count) {
        StringBuilder sb = new StringBuilder(str.length() * count);
        for (int i = 0; i < count; i++) {
            sb.append(str);
        }
        return sb.toString();
    }
}
