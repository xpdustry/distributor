// SPDX-License-Identifier: MIT
package com.xpdustry.nucleus.update;

import com.xpdustry.foundation.plugin.PluginFacade;
import com.xpdustry.nucleus.dependency.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.bouncycastle.bcpg.KeyIdentifier;
import org.bouncycastle.openpgp.PGPSignatureException;
import org.bouncycastle.openpgp.api.OpenPGPCertificate;
import org.bouncycastle.openpgp.api.OpenPGPDetachedSignatureProcessor;
import org.bouncycastle.openpgp.api.OpenPGPKeyReader;
import org.bouncycastle.openpgp.api.OpenPGPSignature;
import org.bouncycastle.util.encoders.Hex;

/// Accepts files signed by a valid subkey of the pinned certificate carrying the `repository@xpdustry.com` hashed
/// notation for the expected repository.
public final class SignatureVerifier {

    private static final String XPDUSTRY_FINGERPRINT = "FEDDDE64C064D93A5AB7FB9ECE816250EED518B5";
    private static final URI XPDUSTRY_WKD =
            URI.create("https://xpdustry.com/.well-known/openpgpkey/hu/t5s8ztdbon8yzntexy6oz5y48etqsnbb");
    private static final String REPOSITORY_NOTATION = "repository@xpdustry.com";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final HttpClient http;
    private final String fingerprint;
    private final String repository;
    private final URI source;

    @Inject
    public SignatureVerifier(final HttpClient http, final PluginFacade plugin) {
        this(http, XPDUSTRY_FINGERPRINT, plugin.metadata().repository(), XPDUSTRY_WKD);
    }

    SignatureVerifier(final HttpClient http, final String fingerprint, final String repository, final URI source) {
        this.http = http;
        this.fingerprint = fingerprint;
        this.repository = repository;
        this.source = source;
    }

    /// Returns whether a subkey of this repository signed the file, according to the certificate currently published.
    ///
    /// The certificate is fetched every time, so rotations and revocations apply without updating the server first.
    ///
    /// @throws IOException if the certificate is unavailable, or is not the pinned one
    boolean verify(final Path file, final Path signature) throws IOException, InterruptedException {
        final var certificate = this.fetchCertificate();
        try (final var data = Files.newInputStream(file);
                final var signatures = Files.newInputStream(signature)) {
            // The processor drops signatures of keys outside the certificate, and checks the others
            for (final var candidate : new OpenPGPDetachedSignatureProcessor()
                    .addVerificationCertificate(certificate)
                    .addSignatures(signatures)
                    .process(data)) {
                final var issuer = candidate.getIssuer();
                if (issuer != null
                        && !issuer.isPrimaryKey()
                        && isValid(candidate)
                        && this.matchesRepository(issuer, candidate)) {
                    return true;
                }
            }
            return false;
        }
    }

    private OpenPGPCertificate fetchCertificate() throws IOException, InterruptedException {
        final var response = this.http.send(
                HttpRequest.newBuilder(this.source).timeout(TIMEOUT).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IOException("Failed to fetch the signing certificate from " + this.source + " (status_code="
                    + response.statusCode() + ")");
        }
        final var certificate = new OpenPGPKeyReader().parseCertificate(response.body());
        if (certificate == null
                || !certificate.getKeyIdentifier().matchesExplicit(new KeyIdentifier(Hex.decode(this.fingerprint)))) {
            throw new IOException("The certificate at " + this.source + " is not the one of " + this.fingerprint);
        }
        return certificate;
    }

    private boolean matchesRepository(
            final OpenPGPCertificate.OpenPGPComponentKey issuer,
            final OpenPGPSignature.OpenPGPDocumentSignature candidate) {
        final var binding = issuer.getCertification(candidate.getCreationTime());
        if (binding == null) {
            return false;
        }
        final var hashed = binding.getSignature().getHashedSubPackets();
        if (hashed == null) {
            return false;
        }
        for (final var notation : hashed.getNotationDataOccurrences(REPOSITORY_NOTATION)) {
            if (notation.isHumanReadable() && this.repository.equals(notation.getNotationValue())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isValid(final OpenPGPSignature.OpenPGPDocumentSignature signature) {
        try {
            return signature.isValid();
        } catch (final PGPSignatureException e) {
            return false;
        }
    }
}
