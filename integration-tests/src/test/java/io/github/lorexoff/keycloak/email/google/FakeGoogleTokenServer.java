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

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;

/**
 * Answers for {@code https://oauth2.googleapis.com}, behind an HTTP proxy.
 * <p>
 * The provider's token endpoint is a constant, because an option for it could send a signed assertion to
 * another server. The test therefore changes nothing in the provider: it gives Keycloak's HTTP client a proxy for
 * that one host, and a truststore with this server's certificate, as an administrator could.
 */
final class FakeGoogleTokenServer {

    static final String HOST = "oauth2.googleapis.com";

    private static final String PASSWORD = "changeit";
    private static final Pattern CONTENT_LENGTH = Pattern.compile("(?im)^content-length: *(\\d+)");

    private final List<Exchange> exchanges = Collections.synchronizedList(new ArrayList<>());
    private final ServerSocket server;
    private final SSLSocketFactory tls;
    private final Path certificate;
    private final String responseBody;

    /** What arrived: the tunnel that was asked for, and the request inside it. */
    record Exchange(String tunnel, String requestLine, String body) {
    }

    FakeGoogleTokenServer(Path directory, String responseBody) throws Exception {
        this.responseBody = responseBody;
        Path keyStore = directory.resolve("google.p12");
        certificate = directory.resolve("google.pem");
        keytool("-genkeypair", "-keystore", keyStore.toString(), "-storetype", "PKCS12", "-storepass", PASSWORD,
                "-alias", "google", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=" + HOST, "-ext", "san=dns:" + HOST);
        keytool("-exportcert", "-rfc", "-keystore", keyStore.toString(), "-storepass", PASSWORD, "-alias", "google",
                "-file", certificate.toString());
        tls = socketFactory(keyStore);
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread thread = new Thread(this::serve, "fake-google-token-server");
        thread.setDaemon(true);
        thread.start();
    }

    String proxyUrl() {
        return "http://127.0.0.1:" + server.getLocalPort();
    }

    Path certificate() {
        return certificate;
    }

    List<Exchange> exchanges() {
        return List.copyOf(exchanges);
    }

    private void serve() {
        while (!server.isClosed()) {
            try (Socket connection = server.accept()) {
                connection.setSoTimeout(10_000);
                answer(connection);
            } catch (IOException e) {
                // The send that needed the token fails, and the test with it.
                e.printStackTrace();
            }
        }
    }

    private void answer(Socket connection) throws IOException {
        String tunnel = firstLine(readHead(connection.getInputStream()));
        write(connection.getOutputStream(), "HTTP/1.1 200 Connection established\r\n\r\n");
        try (Socket secure = tls.createSocket(connection, null, true)) {
            InputStream in = secure.getInputStream();
            String head = readHead(in);
            Matcher length = CONTENT_LENGTH.matcher(head);
            String body = length.find()
                    ? new String(in.readNBytes(Integer.parseInt(length.group(1))), StandardCharsets.UTF_8) : "";
            exchanges.add(new Exchange(tunnel, firstLine(head), body));
            write(secure.getOutputStream(), "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n"
                    + "Content-Length: " + responseBody.length() + "\r\n\r\n" + responseBody);
        }
    }

    /** One byte at a time, so that nothing after the headers is consumed. */
    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        while (!head.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n")) {
            int next = in.read();
            if (next == -1) {
                throw new EOFException("Connection closed before the end of the headers");
            }
            head.write(next);
        }
        return head.toString(StandardCharsets.US_ASCII);
    }

    private static String firstLine(String head) {
        return head.substring(0, head.indexOf("\r\n"));
    }

    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static SSLSocketFactory socketFactory(Path keyStore) throws Exception {
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keyStore)) {
            keys.load(in, PASSWORD.toCharArray());
        }
        KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, PASSWORD.toCharArray());
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(managers.getKeyManagers(), null, null);
        return context.getSocketFactory();
    }

    private static void keytool(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "keytool").toString()));
        command.addAll(List.of(arguments));
        int exit = new ProcessBuilder(command).inheritIO().start().waitFor();
        if (exit != 0) {
            throw new IllegalStateException("keytool failed with exit code " + exit);
        }
    }
}
