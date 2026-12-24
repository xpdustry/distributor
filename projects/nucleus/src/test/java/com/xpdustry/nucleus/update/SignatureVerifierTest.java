// SPDX-License-Identifier: MIT
package com.xpdustry.nucleus.update;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class SignatureVerifierTest {

    @TempDir
    private Path directory;

    private final HttpClient http = HttpClient.newHttpClient();
    private final AtomicReference<byte[]> certificate = new AtomicReference<>();
    private HttpServer server;

    @BeforeEach
    void setup() throws IOException {
        this.certificate.set(TestKeys.bytes("certificate.asc"));
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        this.server.createContext("/", exchange -> {
            final var body = this.certificate.get();
            exchange.sendResponseHeaders(body.length == 0 ? 500 : 200, body.length == 0 ? -1 : body.length);
            try (final var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        this.server.start();
    }

    @AfterEach
    void teardown() {
        this.server.stop(0);
        this.http.close();
    }

    @Test
    void accepts_only_a_subkey_tagged_for_the_repository() throws Exception {
        final var file = this.plugin();
        final var signature = TestKeys.sign(file, TestKeys.TRUSTED_SIGNING_KEY);
        assertThat(this.verifier().verify(file, signature)).isTrue();
        assertThat(this.verifier("xpdustry/nohorny").verify(file, signature)).isFalse();
    }

    @Test
    void rejects_an_untagged_subkey() throws Exception {
        final var file = this.plugin();
        final var signature = TestKeys.sign(file, TestKeys.UNTAGGED_SIGNING_KEY);
        assertThat(this.verifier().verify(file, signature)).isFalse();
    }

    @Test
    void rejects_a_tampered_file() throws Exception {
        final var file = this.plugin();
        final var signature = TestKeys.sign(file, TestKeys.TRUSTED_SIGNING_KEY);
        Files.writeString(file, "a malicious plugin");
        assertThat(this.verifier().verify(file, signature)).isFalse();
    }

    @Test
    void rejects_a_revoked_subkey() throws Exception {
        // Signed before the subkey was revoked as compromised, which invalidates its past signatures too
        final var file =
                Files.writeString(this.directory.resolve("payload.txt"), TestKeys.resource("revoked-payload.txt"));
        final var signature = Files.writeString(
                this.directory.resolve("payload.txt.asc"), TestKeys.resource("revoked-payload.txt.asc"));
        assertThat(this.verifier().verify(file, signature)).isFalse();
    }

    @Test
    void picks_up_a_rotated_subkey() throws Exception {
        final var file = this.plugin();
        final var signature = TestKeys.sign(file, TestKeys.ROTATED_SIGNING_KEY);
        final var verifier = this.verifier();
        assertThat(verifier.verify(file, signature)).isFalse();

        this.certificate.set(TestKeys.bytes("certificate-rotated.pgp"));
        assertThat(verifier.verify(file, signature)).isTrue();
    }

    @Test
    void refuses_to_verify_without_the_pinned_certificate() throws Exception {
        final var file = this.plugin();
        final var signature = TestKeys.sign(file, TestKeys.TRUSTED_SIGNING_KEY);

        this.certificate.set(TestKeys.bytes("impostor-certificate.asc"));
        assertThatThrownBy(() -> this.verifier().verify(file, signature)).hasMessageContaining("is not the one of");

        this.certificate.set(new byte[0]);
        assertThatThrownBy(() -> this.verifier().verify(file, signature)).hasMessageContaining("status_code=500");
    }

    private Path plugin() throws IOException {
        return Files.writeString(this.directory.resolve("plugin.jar"), "a plugin");
    }

    private SignatureVerifier verifier() {
        return this.verifier(TestKeys.REPOSITORY);
    }

    private SignatureVerifier verifier(final String repository) {
        final var source =
                URI.create("http://127.0.0.1:" + this.server.getAddress().getPort());
        return new SignatureVerifier(this.http, TestKeys.FINGERPRINT, repository, source);
    }
}
