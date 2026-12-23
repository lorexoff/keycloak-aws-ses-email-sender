/*
 * Copyright 2026 The keycloak-email-senders authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.lorexoff.keycloak.email.core;

import java.nio.file.Files;
import java.nio.file.Path;

import org.keycloak.email.EmailException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProjectedTokenFileTest {

    private static final String SETTING = "EXAMPLE_TOKEN_FILE";

    @TempDir
    Path directory;

    @Test
    void readsTheFileAgainEveryTime() throws Exception {
        Path file = Files.writeString(directory.resolve("token"), "first.token\n");
        assertThat(ProjectedTokenFile.read(SETTING, file.toString()).value(), is("first.token"));

        Files.writeString(file, "rotated.token\n");
        assertThat(ProjectedTokenFile.read(SETTING, file.toString()).value(), is("rotated.token"));
    }

    @Test
    void namesTheSettingAndTheFileWhenItCannotBeRead() {
        String missing = directory.resolve("missing").toString();

        assertThat(failure(missing), is("EXAMPLE_TOKEN_FILE points at " + missing + ", which cannot be read"));
        assertThat(failure("\0"), containsString("cannot be read"));
        assertThat("a directory", failure(directory.toString()), containsString("cannot be read"));
    }

    @Test
    void refusesAnEmptyFile() throws Exception {
        Path file = Files.writeString(directory.resolve("token"), "\n");

        assertThat(failure(file.toString()), is("EXAMPLE_TOKEN_FILE points at " + file + ", which is empty"));
    }

    @Test
    void refusesAFileThatIsNotATokenWithoutQuotingIt() throws Exception {
        Path large = Files.writeString(directory.resolve("large"), "x".repeat(ProjectedTokenFile.MAX_BYTES + 1));
        Path binary = Files.writeString(directory.resolve("binary"), "secret\nsecret");

        assertThat(failure(large.toString()), containsString("is larger than 65536 bytes"));
        assertThat(failure(binary.toString()), containsString("not printable ASCII"));
        assertThat(failure(binary.toString()), not(containsString("secret")));
    }

    private static String failure(String path) {
        return assertThrows(EmailException.class, () -> ProjectedTokenFile.read(SETTING, path)).getMessage();
    }
}
