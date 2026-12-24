// SPDX-License-Identifier: MIT
package com.xpdustry.nucleus.update;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.bouncycastle.openpgp.PGPException;
import org.bouncycastle.openpgp.api.OpenPGPDetachedSignatureGenerator;
import org.bouncycastle.openpgp.api.OpenPGPKeyReader;

/// Throwaway GPG keys for tests: a certificate with signing subkeys tagged for `xpdustry/monorepo`,
/// `xpdustry/nohorny`, an untagged subkey, a compromised revoked subkey, and a rotated subkey.
final class TestKeys {

    static final String FINGERPRINT = "EF47D4688EEDC01609C8195FBDD692BF20622318";
    static final String REPOSITORY = "xpdustry/monorepo";
    static final String TRUSTED_SIGNING_KEY = "trusted-signing-key.asc";
    static final String OTHER_SIGNING_KEY = "other-signing-key.asc";
    static final String UNTAGGED_SIGNING_KEY = "untagged-signing-key.asc";
    static final String ROTATED_SIGNING_KEY = "rotated-signing-key.asc";

    private TestKeys() {}

    static byte[] bytes(final String name) throws IOException {
        try (final InputStream input = Objects.requireNonNull(TestKeys.class.getResourceAsStream(name))) {
            return input.readAllBytes();
        }
    }

    static String resource(final String name) throws IOException {
        return new String(bytes(name), StandardCharsets.UTF_8);
    }

    /// Signs the file with the given key, next to it.
    static Path sign(final Path file, final String key) throws IOException, PGPException {
        final var signer =
                new OpenPGPDetachedSignatureGenerator().addSigningKey(new OpenPGPKeyReader().parseKey(bytes(key)));
        try (final var input = Files.newInputStream(file)) {
            final var signature = file.resolveSibling(file.getFileName() + ".asc");
            Files.writeString(signature, signer.sign(input).getFirst().toAsciiArmoredString());
            return signature;
        }
    }
}
