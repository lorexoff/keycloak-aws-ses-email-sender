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

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

import org.keycloak.email.EmailException;

/** The identity token that a platform, such as Kubernetes, writes to a file and replaces before it expires. */
public final class ProjectedTokenFile {

    /** Far above any token, and low enough that a wrong path cannot fill the heap. */
    static final int MAX_BYTES = 64 * 1024;

    private ProjectedTokenFile() {
    }

    /**
     * Reads the file again at every call: the platform rotates it, and the content read at boot stops being
     * accepted.
     *
     * @param setting the option or environment variable that holds the path, for the error messages
     */
    public static Secret read(String setting, String path) throws EmailException {
        String location = setting + " points at " + path + ", which ";
        byte[] content;
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            content = in.readNBytes(MAX_BYTES + 1);
        } catch (IOException | InvalidPathException e) {
            throw new EmailException(location + "cannot be read", e);
        }
        if (content.length > MAX_BYTES) {
            throw new EmailException(location + "is larger than " + MAX_BYTES + " bytes, so it is not a token");
        }
        try {
            return new Secret(new String(content, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new EmailException(location + e.getMessage());
        }
    }
}
