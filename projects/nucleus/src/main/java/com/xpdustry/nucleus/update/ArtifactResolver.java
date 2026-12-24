// SPDX-License-Identifier: MIT
package com.xpdustry.nucleus.update;

import com.xpdustry.nucleus.http.URIBuilder;
import com.xpdustry.nucleus.version.NucleusVersion;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

/// Downloads the distributions: the manifest is signed by xpdustry, and vouches for the other files with their sha256.
final class ArtifactResolver {

    private static final Duration TIMEOUT = Duration.ofMinutes(1);

    private final HttpClient http;
    private final URI repository;
    private final SignatureVerifier verifier;
    private final Path directory;

    ArtifactResolver(
            final HttpClient http, final URI repository, final SignatureVerifier verifier, final Path directory) {
        this.http = http;
        this.repository = repository;
        this.verifier = verifier;
        this.directory = directory;
    }

    /// Downloads the latest distribution manifest of the channel.
    ///
    /// @throws IOException if there is none, or it is not signed by xpdustry
    Path manifest(final boolean snapshots) throws IOException, InterruptedException {
        final var artifact = DistributionManifest.ARTIFACT;
        final var version = this.latest(artifact, snapshots);
        final var uri = version.isEmpty() ? Optional.<URI>empty() : this.locate(artifact, version.get(), null, "json");
        if (uri.isEmpty()) {
            throw new IOException("No distribution is published");
        }
        final var file = this.download(uri.get());
        final var signature = this.download(URI.create(uri.get() + ".asc"));
        if (!this.verifier.verify(file, signature)) {
            throw new IOException("The file at " + uri.get() + " is not signed by xpdustry");
        }
        return file;
    }

    /// Downloads the plugin jar of that version, published as the classifier "plugin" of the artifact of its name.
    Path plugin(final String name, final NucleusVersion version, final String sha256)
            throws IOException, InterruptedException {
        final var uri = this.locate(name, version, "plugin", "jar")
                .orElseThrow(() -> new IOException("No jar published for " + name + " " + version));
        return this.file(uri, sha256);
    }

    /// Downloads a file of the distribution.
    ///
    /// @throws IOException if it is unavailable, or does not have that sha256
    Path file(final URI uri, final String sha256) throws IOException, InterruptedException {
        final var file = this.download(uri);
        if (!UpdateStager.sha256(file).equals(sha256)) {
            throw new IOException(file.getFileName() + " does not match the distribution, retrying later");
        }
        return file;
    }

    private Optional<URI> locate(
            final String artifact,
            final NucleusVersion version,
            final @Nullable String classifier,
            final String extension)
            throws IOException, InterruptedException {
        final var name = version.toString();
        if (!version.snapshot()) {
            return Optional.of(this.uri(artifact, false, name, name, classifier, extension));
        }
        // The files of a snapshot are named after the time it was published
        final var metadata = this.fetchMetadata(
                this.artifact(artifact, true).addPathSegment(name).build());
        if (metadata.isEmpty()) {
            return Optional.empty();
        }
        final var nodes = metadata.get().getElementsByTagName("snapshotVersion");
        for (int i = 0; i < nodes.getLength(); i++) {
            final var node = (Element) nodes.item(i);
            if (text(node, "classifier").equals(classifier == null ? "" : classifier)
                    && text(node, "extension").equals(extension)) {
                return Optional.of(this.uri(artifact, true, name, text(node, "value"), classifier, extension));
            }
        }
        return Optional.empty();
    }

    private Optional<NucleusVersion> latest(final String artifact, final boolean snapshots)
            throws IOException, InterruptedException {
        return this.fetchMetadata(this.artifact(artifact, snapshots).build())
                .flatMap(document -> texts(document, "version").stream()
                        .flatMap(version -> parse(version).stream())
                        .filter(version -> version.snapshot() == snapshots)
                        .max(Comparator.naturalOrder()));
    }

    private Path download(final URI uri) throws IOException, InterruptedException {
        Files.createDirectories(this.directory);
        final var path = uri.getPath();
        final var target = this.directory.resolve(path.substring(path.lastIndexOf('/') + 1));
        final var response = this.http.send(
                HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET().build(), HttpResponse.BodyHandlers.ofFile(target));
        if (response.statusCode() != 200) {
            throw new IOException("Failed to download " + uri + " (status_code=" + response.statusCode() + ")");
        }
        return target;
    }

    private URIBuilder artifact(final String artifact, final boolean snapshots) {
        return new URIBuilder(this.repository)
                .addPathSegment(snapshots ? "snapshots" : "releases")
                .addPathSegment("com")
                .addPathSegment("xpdustry")
                .addPathSegment(artifact);
    }

    private URI uri(
            final String artifact,
            final boolean snapshots,
            final String version,
            final String file,
            final @Nullable String classifier,
            final String extension) {
        final var suffix = classifier == null ? "" : "-" + classifier;
        return this.artifact(artifact, snapshots)
                .addPathSegment(version)
                .addPathSegment(artifact + "-" + file + suffix + "." + extension)
                .build();
    }

    private Optional<Document> fetchMetadata(final URI directory) throws IOException, InterruptedException {
        final var uri = URI.create(directory + "/maven-metadata.xml");
        final var response = this.http.send(
                HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        try (final var body = response.body()) {
            return switch (response.statusCode()) {
                case 200 -> Optional.of(parse(body));
                case 404 -> Optional.empty();
                default ->
                    throw new IOException("Failed to fetch " + uri + " (status_code=" + response.statusCode() + ")");
            };
        }
    }

    private static Document parse(final InputStream input) throws IOException {
        try {
            final var factory = DocumentBuilderFactory.newInstance();
            // The metadata never declares a doctype, refusing one rules out the entity expansion attacks
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder().parse(input);
        } catch (final ParserConfigurationException | SAXException e) {
            throw new IOException("Invalid Maven metadata", e);
        }
    }

    private static Optional<NucleusVersion> parse(final String version) {
        try {
            return Optional.of(new NucleusVersion(version));
        } catch (final IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static List<String> texts(final Document document, final String tag) {
        final var nodes = document.getElementsByTagName(tag);
        final var texts = new ArrayList<String>(nodes.getLength());
        for (int i = 0; i < nodes.getLength(); i++) {
            texts.add(nodes.item(i).getTextContent().trim());
        }
        return texts;
    }

    private static String text(final Element element, final String tag) {
        final var nodes = element.getElementsByTagName(tag);
        return nodes.getLength() == 0 ? "" : nodes.item(0).getTextContent().trim();
    }
}
