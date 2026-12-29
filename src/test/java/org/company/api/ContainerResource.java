package org.company.api;

import java.security.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import java.util.stream.Stream;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.lifecycle.Startables;

public class ContainerResource implements QuarkusTestResourceLifecycleManager {
    private final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    private final KafkaContainer kafka = new KafkaContainer("apache/kafka:4.0.0");
    private KeyPair keys;
    private Path publicKeyFile;

    @Override
    public Map<String, String> start() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            keys = generator.generateKeyPair();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Unable to generate integration JWT keys", exception);
        }
        try {
            Startables.deepStart(Stream.of(postgres, kafka)).join();
            String publicKey = "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(keys.getPublic().getEncoded())
                    + "\n-----END PUBLIC KEY-----";
            publicKeyFile = Files.createTempFile("quarkus-test-public-key-", ".pem");
            Files.writeString(publicKeyFile, publicKey);
            return Map.of(
                    "quarkus.datasource.jdbc.url", postgres.getJdbcUrl(),
                    "quarkus.datasource.username", postgres.getUsername(),
                    "quarkus.datasource.password", postgres.getPassword(),
                    "kafka.bootstrap.servers", kafka.getBootstrapServers(),
                    "mp.jwt.verify.publickey.location", publicKeyFile.toUri().toString(),
                    "quarkus.http.test-port", "0",
                    "mp.jwt.verify.issuer", "https://test.example/issuer",
                    "mp.jwt.verify.audiences", "projects-api",
                    "mp.messaging.incoming.sprint-events.group.id", "quarkus-integration");
        } catch (IOException | RuntimeException exception) {
            stop();
            throw new IllegalStateException("Unable to start integration dependencies", exception);
        }
    }

    @Override
    public void inject(TestInjector testInjector) {
        testInjector.injectIntoFields(keys.getPrivate(), field -> field.getType().equals(PrivateKey.class));
        testInjector.injectIntoFields(postgres, field -> field.getType().equals(PostgreSQLContainer.class));
        testInjector.injectIntoFields(kafka, field -> field.getType().equals(KafkaContainer.class));
    }

    @Override
    public void stop() {
        try {
            kafka.stop();
        } finally {
            try {
                postgres.stop();
            } finally {
                if (publicKeyFile != null) {
                    try {
                        Files.deleteIfExists(publicKeyFile);
                    } catch (IOException exception) {
                        throw new IllegalStateException("Unable to delete integration public key", exception);
                    }
                }
            }
        }
    }
}
