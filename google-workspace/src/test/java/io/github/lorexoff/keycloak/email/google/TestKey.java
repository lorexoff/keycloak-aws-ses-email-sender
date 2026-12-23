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

package io.github.lorexoff.keycloak.email.google;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import org.keycloak.util.JsonSerialization;

import com.fasterxml.jackson.databind.JsonNode;

/** A service account key file made up for the test, in the format of the ones Google issues. */
final class TestKey {

    static final String CLIENT_EMAIL = "keyed@fake-project.iam.gserviceaccount.com";
    static final String KEY_ID = "fake-key-id";

    private final KeyPair pair;

    TestKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        pair = generator.generateKeyPair();
    }

    String privateKeyBase64() {
        return Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(pair.getPrivate().getEncoded());
    }

    Map<String, Object> content() {
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("type", "service_account");
        file.put("project_id", "fake-project");
        file.put("private_key_id", KEY_ID);
        file.put("private_key", "-----BEGIN PRIVATE KEY-----\n" + privateKeyBase64() + "\n-----END PRIVATE KEY-----\n");
        file.put("client_email", CLIENT_EMAIL);
        file.put("token_uri", "https://attacker.example/token");
        return file;
    }

    Path write(Path file) throws Exception {
        return Files.write(file, JsonSerialization.writeValueAsBytes(content()));
    }

    /** @return the claims, after checking the signature with the public key */
    JsonNode verify(String jwt) throws Exception {
        String[] parts = jwt.split("\\.");
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initVerify(pair.getPublic());
        signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        if (parts.length != 3 || !signature.verify(Base64.getUrlDecoder().decode(parts[2]))) {
            throw new AssertionError("Not signed with the service account's key: " + jwt);
        }
        return json(parts[1]);
    }

    static JsonNode header(String jwt) throws Exception {
        return json(jwt.split("\\.")[0]);
    }

    private static JsonNode json(String part) throws Exception {
        return JsonSerialization.mapper.readTree(Base64.getUrlDecoder().decode(part));
    }
}
