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

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.lorexoff.keycloak.email.core.HttpTransport;
import io.github.lorexoff.keycloak.email.core.Timeouts;

import org.keycloak.email.EmailException;
import org.keycloak.util.JsonSerialization;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Signs with the private key in a service account's JSON key file.
 * <p>
 * The file is read for every signature, about once an hour: a rotated key takes effect without a
 * restart, and the key does not stay in memory. The {@code token_uri} in it is ignored, because an edited file could
 * otherwise send the assertion to another server.
 */
final class KeyFileSigner implements AssertionSigner {

    /** Far above any key file, and low enough that a wrong path cannot fill the heap. */
    static final int MAX_BYTES = 64 * 1024;

    private final String path;

    KeyFileSigner(String path) {
        this.path = path;
    }

    @Override
    public String sign(Map<String, Object> claims, HttpTransport transport, Timeouts timeouts) throws EmailException {
        JsonNode file = read();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        header.put("kid", field(file, "private_key_id"));
        Map<String, Object> payload = new LinkedHashMap<>(claims);
        payload.put("iss", field(file, "client_email"));
        PrivateKey key = privateKey(field(file, "private_key"));
        try {
            String content = encode(JsonSerialization.writeValueAsBytes(header)) + "."
                    + encode(JsonSerialization.writeValueAsBytes(payload));
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(key);
            signature.update(content.getBytes(StandardCharsets.US_ASCII));
            return content + "." + encode(signature.sign());
        } catch (IOException | GeneralSecurityException e) {
            throw new EmailException("Could not sign with the private key in " + path, e);
        }
    }

    @Override
    public int maxRequests() {
        return 0;
    }

    private JsonNode read() throws EmailException {
        byte[] content;
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            content = in.readNBytes(MAX_BYTES + 1);
        } catch (IOException | InvalidPathException e) {
            throw new EmailException(location() + "cannot be read", e);
        }
        if (content.length > MAX_BYTES) {
            throw new EmailException(location() + "is larger than " + MAX_BYTES + " bytes, so it is not a key file");
        }
        JsonNode file;
        try {
            file = JsonSerialization.mapper.readTree(content);
        } catch (IOException e) {
            // Without the cause: Jackson quotes the text it could not read, which can be the key.
            throw new EmailException(location() + "is not JSON");
        }
        if (!"service_account".equals(file.path("type").asText())) {
            throw new EmailException(location() + "is not a service account key: its type is not service_account");
        }
        return file;
    }

    private String field(JsonNode file, String name) throws EmailException {
        String value = file.path(name).asText("");
        if (value.isBlank()) {
            throw new EmailException(location() + "has no " + name);
        }
        return value;
    }

    private PrivateKey privateKey(String pem) throws EmailException {
        String base64 = pem.replaceAll("-----(BEGIN|END) PRIVATE KEY-----|\\s", "");
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(
                    new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // Without the cause: nothing guarantees that its message does not describe the key.
            throw new EmailException(location() + "has a private_key that is not an RSA key in PKCS #8 PEM format");
        }
    }

    private String location() {
        return GoogleWorkspaceConfig.KEY_FILE + " points at " + path + ", which ";
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
