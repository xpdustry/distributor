// SPDX-License-Identifier: MIT
package com.xpdustry.nucleus.update;

import com.xpdustry.nucleus.version.NucleusVersion;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class ArtifactResolverTest {

    private static final String TIMESTAMP = "20261027.120000-2";
    private static final TestDistribution SNAPSHOT =
            TestDistribution.of("2026.10.1-SNAPSHOT", "b", Instant.parse("2026-10-27T12:00:00Z"));

    @TempDir
    private Path directory;

    private final HttpClient http = HttpClient.newHttpClient();
    private TestRepository repository;
    private ArtifactResolver resolver;

    @BeforeEach
    void setup() throws IOException {
        this.repository = new TestRepository(this.directory.resolve("repository"));
        this.resolver = new ArtifactResolver(
                this.http,
                this.repository.uri(),
                this.repository.verifier(this.http),
                this.directory.resolve("resolved"));
    }

    @AfterEach
    void teardown() {
        this.repository.close();
        this.http.close();
    }

    @Test
    void downloads_the_timestamped_files_of_a_snapshot() throws Exception {
        this.repository.publish(SNAPSHOT, TIMESTAMP, TestKeys.TRUSTED_SIGNING_KEY);
        assertThat(this.resolver.manifest(true)).hasFileName("monorepo-distribution-2026.10.1-" + TIMESTAMP + ".json");
        assertThat(this.nucleus(SNAPSHOT.jar("nucleus")))
                .hasFileName("nucleus-2026.10.1-" + TIMESTAMP + "-plugin.jar")
                .hasBinaryContent(SNAPSHOT.jar("nucleus"));
    }

    @Test
    void refuses_a_tampered_manifest() throws Exception {
        this.repository.publish(SNAPSHOT, TIMESTAMP, TestKeys.TRUSTED_SIGNING_KEY);
        Files.writeString(this.resolver.manifest(true), "");
        final var published = this.directory
                .resolve("repository/snapshots/com/xpdustry/monorepo-distribution/2026.10.1-SNAPSHOT")
                .resolve("monorepo-distribution-2026.10.1-" + TIMESTAMP + ".json");
        Files.writeString(published, "a malicious manifest");
        assertThatThrownBy(() -> this.resolver.manifest(true))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("is not signed by xpdustry");
    }

    @Test
    void refuses_a_tampered_jar() throws Exception {
        this.repository.publish(SNAPSHOT, TIMESTAMP, TestKeys.TRUSTED_SIGNING_KEY);
        Files.writeString(this.repository.jar(SNAPSHOT, "nucleus", TIMESTAMP), "a malicious nucleus");
        assertThatThrownBy(() -> this.nucleus(SNAPSHOT.jar("nucleus")))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("does not match the distribution");
    }

    @Test
    void refuses_a_missing_distribution() {
        assertThatThrownBy(() -> this.resolver.manifest(false))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("No distribution is published");
    }

    private Path nucleus(final byte[] content) throws IOException, InterruptedException {
        return this.resolver.plugin(
                "nucleus", new NucleusVersion("2026.10.1-SNAPSHOT"), TestDistribution.sha256(content));
    }
}
