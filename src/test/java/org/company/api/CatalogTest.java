package org.company.api;

import java.security.PrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import jakarta.inject.Inject;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import io.smallrye.jwt.build.Jwt;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.*;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@QuarkusTestResource(ContainerResource.class)
class CatalogTest {
    private static boolean migrationsVerified;
    PrivateKey signingKey;
    PostgreSQLContainer postgres;
    KafkaContainer kafka;
    @Inject Sql db;
    @Inject Flyway flyway;

    @BeforeEach
    void reset() {
        if (!migrationsVerified) {
            assertEquals(7, flyway.info().applied().length);
            assertEquals(2, count("SELECT count(*) FROM \"Projects\""));
            assertEquals(11, count("SELECT count(*) FROM \"Sprints\""));
            assertEquals(66, count("SELECT count(*) FROM stories"));
            assertEquals(0, count("""
                    SELECT count(*) FROM stories s JOIN "Sprints" p ON s.sprint_id = p."Id"
                    WHERE p."State" = 'Active' AND s.status <> 'Completed'
                    """));
            assertEquals(0, flyway.migrate().migrationsExecuted);
            assertEquals(66, count("SELECT count(*) FROM stories"));
            flyway.validate();
            migrationsVerified = true;
        }
        // Retain increasing IDs so a late Kafka delivery cannot affect the next test's resources.
        db.update("TRUNCATE stories, \"Sprints\", \"Projects\"");
    }

    private int count(String sql) { return db.query(sql, rs -> rs.getInt(1)).getFirst(); }

    private String token(String issuer, String audience, Instant expires) {
        return Jwt.issuer(issuer).subject("integration-user").audience(audience)
                .issuedAt(Instant.now().minusSeconds(300)).expiresAt(expires).sign(signingKey);
    }

    private Response request(String method, String path, Object body, String token) {
        var request = given().contentType("application/json");
        if (body != null) {
            request.body(body);
        }
        if (token != null) {
            request.auth().oauth2(token);
        }
        return request.when().request(method, path);
    }

    private Response request(String method, String path, Object body) {
        return request(method, path, body, token("https://test.example/issuer", "projects-api", Instant.now().plusSeconds(300)));
    }

    private Response success(String method, String path, Object body, int status) {
        Response response = request(method, path, body);
        assertEquals(status, response.statusCode(), response.asString());
        return response;
    }

    private int project(String key, String name) {
        return success("POST", "/api/v1/projects", Map.of("key", key, "displayName", name, "description", "Description"), 201)
                .jsonPath().getInt("id");
    }

    private int sprint(String key, String name) {
        return success("POST", "/api/v1/projects/" + key + "/sprints",
                Map.of("name", name, "startDate", "2027-01-01", "endDate", "2027-01-14"), 201).jsonPath().getInt("id");
    }

    private int story(String key) {
        return success("POST", "/api/v1/projects/" + key + "/stories",
                Map.of("name", "Implement API", "description", "", "storyPoints", 5), 201).jsonPath().getInt("id");
    }

    @Test
    void existingDatabaseCannotBeAutomaticallyAdopted() {
        db.update("CREATE SCHEMA adoption_probe");
        try {
            db.update("CREATE TABLE adoption_probe.existing (id integer)");
            var existing = Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .defaultSchema("adoption_probe").load();
            var failure = assertThrows(FlywayException.class, existing::migrate);
            assertTrue(failure.getMessage().contains("non-empty"), failure.getMessage());
            assertTrue(db.exists("SELECT to_regclass('adoption_probe.existing') IS NOT NULL"));
        } finally {
            db.update("DROP SCHEMA adoption_probe CASCADE");
        }
    }

    @Test
    void publicHealthMetricsAndDocsButProtectedApi() {
        assertEquals(401, request("GET", "/api/v1/projects", null, null).statusCode());
        assertEquals(401, request("GET", "/api/v2/projects", null, null).statusCode());
        Response health = request("GET", "/health", null, null);
        assertEquals(200, health.statusCode());
        assertEquals("healthy", health.jsonPath().getString("status"));
        assertEquals(200, request("GET", "/ready", null, null).statusCode());
        Response metrics = request("GET", "/metrics", null, null);
        assertEquals(200, metrics.statusCode());
        assertTrue(metrics.asString().contains("jvm_memory_used_bytes"));
        Response docs = given().accept("application/json").get("/openapi/v1.json");
        assertEquals(200, docs.statusCode(), docs.asString());
        assertNotNull(docs.jsonPath().getMap("paths").get("/api/v1/projects"));
        assertFalse(docs.jsonPath().getMap("components.securitySchemes").isEmpty());
        assertEquals(200, given().get("/swagger/").statusCode());
    }

    @Test
    void jwtSignatureIssuerAudienceAndExpirationAreVerified() {
        for (String invalid : List.of(
                token("https://wrong.example", "projects-api", Instant.now().plusSeconds(300)),
                token("https://test.example/issuer", "wrong", Instant.now().plusSeconds(300)),
                token("https://test.example/issuer", "projects-api", Instant.now().minusSeconds(120)),
                "invalid.jwt.signature")) {
            assertEquals(401, request("GET", "/api/v1/projects", null, invalid).statusCode());
        }
        assertEquals(200, request("GET", "/api/v1/projects", null).statusCode());
    }

    @Test
    void projectVersionsShareStorageButKeepTheirResponseShapes() {
        Response created = success("POST", "/api/v1/projects/",
                Map.of("key", "ABCDE", "displayName", "Demo", "description", "First"), 201);
        assertTrue(created.header("Location").endsWith("/api/v1/projects/ABCDE"));
        assertEquals("Demo", created.jsonPath().getString("displayName"));
        assertFalse(created.jsonPath().getMap("$").containsKey("name"));
        assertFalse(created.jsonPath().getMap("$").containsKey("createdAt"));
        Response v2 = success("GET", "/api/v2/projects/ABCDE", null, 200);
        assertEquals("Demo", v2.jsonPath().getString("name"));
        assertFalse(Instant.parse(v2.jsonPath().getString("createdAt")).isAfter(Instant.now()));
        assertFalse(v2.jsonPath().getMap("$").containsKey("displayName"));
        success("PUT", "/api/v2/projects/ABCDE", Map.of("name", "Updated", "description", "Second"), 200);
        assertEquals("Updated", success("GET", "/api/v1/projects/ABCDE", null, 200).jsonPath().getString("displayName"));
        assertEquals(1, success("GET", "/api/v2/projects/", null, 200).jsonPath().getList("$").size());
        success("DELETE", "/api/v1/projects/ABCDE", null, 204);
        assertEquals(404, request("GET", "/api/v2/projects/ABCDE", null).statusCode());
        success("POST", "/api/v2/projects", Map.of("key", "FGHIJ", "name", "Second", "description", "Description"), 201);
        success("PUT", "/api/v1/projects/FGHIJ", Map.of("displayName", "Renamed", "description", "Description"), 200);
        success("DELETE", "/api/v2/projects/FGHIJ", null, 204);
    }

    @Test
    void projectValidationAndCaseInsensitiveUniqueNames() {
        for (Object body : List.of(
                Map.of("key", "abcde", "displayName", "Demo", "description", "x"),
                Map.of("key", "ABCDEF", "displayName", "Demo", "description", "x"),
                Map.of("key", "ABCDE", "displayName", " ", "description", "x"),
                Map.of("key", "ABCDE", "displayName", "Demo"),
                Map.of("key", "ABCDE", "displayName", "x".repeat(201), "description", "x"), "null")) {
            assertEquals(400, request("POST", "/api/v1/projects", body).statusCode());
        }
        project("ABCDE", "Demo");
        assertEquals(409, request("POST", "/api/v1/projects",
                Map.of("key", "FGHIJ", "displayName", "demo", "description", "x")).statusCode());
        assertEquals(409, request("POST", "/api/v2/projects",
                Map.of("key", "ABCDE", "name", "Other", "description", "x")).statusCode());
        project("FGHIJ", "Other");
        assertEquals(409, request("PUT", "/api/v2/projects/FGHIJ", Map.of("name", "DEMO", "description", "x")).statusCode());
    }

    @Test
    void sprintDatesNamesProjectScopeAndRestrictedDelete() {
        project("ABCDE", "Demo");
        project("FGHIJ", "Other");
        assertEquals(0, success("GET", "/api/v1/projects/ABCDE/sprints", null, 200).jsonPath().getList("$").size());
        assertEquals(400, request("POST", "/api/v1/projects/ABCDE/sprints",
                Map.of("name", "Sprint", "startDate", "2027-01-14", "endDate", "2027-01-01")).statusCode());
        assertEquals(400, request("POST", "/api/v1/projects/ABCDE/sprints", Map.of("name", "Sprint")).statusCode());
        int id = sprint("ABCDE", "Sprint");
        assertEquals(409, request("POST", "/api/v1/projects/ABCDE/sprints",
                Map.of("name", "sprint", "startDate", "2027-01-01", "endDate", "2027-01-01")).statusCode());
        sprint("FGHIJ", "Sprint");
        assertEquals(404, request("GET", "/api/v1/projects/FGHIJ/sprints/" + id, null).statusCode());
        Response updated = success("PUT", "/api/v1/projects/ABCDE/sprints/" + id,
                Map.of("name", "Renamed", "startDate", "2027-01-02", "endDate", "2027-01-02"), 200);
        assertEquals("New", updated.jsonPath().getString("state"));
        assertEquals(409, request("DELETE", "/api/v1/projects/ABCDE", null).statusCode());
        success("DELETE", "/api/v1/projects/ABCDE/sprints/" + id, null, 204);
    }

    @Test
    void storyPrefixLengthPointsAndRequiredAssignment() {
        project("ABCDE", "Demo");
        String base = "/api/v1/projects/ABCDE/stories";
        for (Object body : List.of(Map.of("name", "Work", "description", "", "storyPoints", 4),
                Map.of("name", "Work"), Map.of("name", "x".repeat(194), "description", ""))) {
            assertEquals(400, request("POST", base, body).statusCode());
        }
        Response created = success("POST", base, Map.of("name", "x".repeat(193), "description", ""), 201);
        assertEquals(200, created.jsonPath().getString("name").length());
        assertTrue(created.jsonPath().getString("name").startsWith("ABCDE: "));
        assertEquals("New", created.jsonPath().getString("status"));
        assertNull(created.jsonPath().get("sprintId"));
        int id = created.jsonPath().getInt("id");
        Response updated = success("PUT", base + "/" + id,
                Map.of("name", "ABCDE: Work", "description", "Updated", "storyPoints", 20), 200);
        assertEquals("ABCDE: Work", updated.jsonPath().getString("name"));
        assertEquals(20, updated.jsonPath().getInt("storyPoints"));
        assertEquals(400, request("PATCH", base + "/" + id + "/sprint", "{}").statusCode());
        assertEquals(400, request("PATCH", base + "/" + id + "/sprint", Map.of("sprintId", 0)).statusCode());
        success("PATCH", base + "/" + id + "/sprint", "{\"sprintId\":null}", 200);
        assertEquals(409, request("DELETE", "/api/v1/projects/ABCDE", null).statusCode());
        success("DELETE", base + "/" + id, null, 204);
        assertEquals(404, request("DELETE", base + "/" + id, null).statusCode());
    }

    @Test
    void assignmentsRequireSameProjectAndUnassignmentBeforeMove() {
        project("ABCDE", "Demo");
        project("FGHIJ", "Other");
        int first = sprint("ABCDE", "First");
        int second = sprint("ABCDE", "Second");
        int foreign = sprint("FGHIJ", "Foreign");
        int story = story("ABCDE");
        String base = "/api/v1/projects/ABCDE/stories/" + story + "/sprint";
        assertEquals(400, request("PATCH", base, Map.of("sprintId", foreign)).statusCode());
        assertEquals(404, request("GET", "/api/v1/projects/FGHIJ/stories/" + story, null).statusCode());
        success("PATCH", base, Map.of("sprintId", first), 200);
        success("PATCH", base, Map.of("sprintId", first), 200);
        assertEquals(409, request("PATCH", base, Map.of("sprintId", second)).statusCode());
        assertEquals(1, success("GET", "/api/v1/projects/ABCDE/sprints/" + first + "/stories", null, 200)
                .jsonPath().getList("$").size());
        assertEquals(409, request("DELETE", "/api/v1/projects/ABCDE/sprints/" + first, null).statusCode());
        success("PATCH", base, "{\"sprintId\":null}", 200);
        success("PATCH", base, Map.of("sprintId", second), 200);
    }

    @Test
    void sprintLifecyclePublishesKafkaAndUpdatesStories() {
        project("ABCDE", "Demo");
        int first = sprint("ABCDE", "First");
        int second = sprint("ABCDE", "Second");
        int story = story("ABCDE");
        String sprintBase = "/api/v1/projects/ABCDE/sprints/";
        String storyBase = "/api/v1/projects/ABCDE/stories/" + story;
        success("PATCH", storyBase + "/sprint", Map.of("sprintId", first), 200);
        assertEquals(409, request("PATCH", sprintBase + first + "/close", null).statusCode());
        assertEquals("Active", success("PATCH", sprintBase + first + "/activate", null, 200).jsonPath().getString("state"));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertEquals("Ready", success("GET", storyBase, null, 200).jsonPath().getString("status")));
        assertEquals(409, request("PATCH", sprintBase + second + "/activate", null).statusCode());
        assertEquals(409, request("PATCH", sprintBase + first + "/activate", null).statusCode());
        assertEquals(409, request("PATCH", sprintBase + first + "/close", null).statusCode());
        assertEquals(409, request("PATCH", storyBase + "/status", Map.of("status", "Completed")).statusCode());
        for (String status : List.of("Development", "Test", "Completed")) {
            success("PATCH", storyBase + "/status", Map.of("status", status), 200);
        }
        assertEquals("Closed", success("PATCH", sprintBase + first + "/close", null, 200).jsonPath().getString("state"));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertEquals("Closed", success("GET", storyBase, null, 200).jsonPath().getString("status")));
        assertEquals(409, request("PATCH", storyBase + "/sprint", "{\"sprintId\":null}").statusCode());
        int another = story("ABCDE");
        assertEquals(409, request("PATCH", "/api/v1/projects/ABCDE/stories/" + another + "/sprint",
                Map.of("sprintId", first)).statusCode());
        success("PATCH", sprintBase + second + "/activate", null, 200);
    }

    @Test
    void manualStoryStatusTransitionsAreForwardOnly() {
        project("ABCDE", "Demo");
        int story = story("ABCDE");
        String base = "/api/v1/projects/ABCDE/stories/" + story + "/status";
        for (String status : List.of("New", "Ready", "Closed", "unknown")) {
            assertEquals(409, request("PATCH", base, Map.of("status", status)).statusCode());
        }
        for (String status : List.of("In preparation", "Ready", "Development", "Test", "Completed")) {
            assertEquals(status, success("PATCH", base, Map.of("status", status), 200).jsonPath().getString("status"));
        }
        assertEquals(409, request("PATCH", base, Map.of("status", "Completed")).statusCode());
    }

    @Test
    void dotnetEventFormatAndDuplicateDeliveryAreSupported() throws Exception {
        int project = project("ABCDE", "Demo");
        int sprint = sprint("ABCDE", "First");
        int story = story("ABCDE");
        success("PATCH", "/api/v1/projects/ABCDE/stories/" + story + "/sprint", Map.of("sprintId", sprint), 200);
        String event = """
                {"eventId":"%s","sprintId":%d,"projectId":%d,"lastState":"New","newState":"Active",
                 "timestamp":"2026-12-29T09:00:00Z","eventType":"SprintStateChangedEvent"}
                """.formatted(UUID.randomUUID(), sprint, project);
        try (var producer = new KafkaProducer<String, String>(Map.of(
                "bootstrap.servers", kafka.getBootstrapServers(),
                "key.serializer", "org.apache.kafka.common.serialization.StringSerializer",
                "value.serializer", "org.apache.kafka.common.serialization.StringSerializer"))) {
            producer.send(new ProducerRecord<>("sprint-state-changed", Integer.toString(sprint), event)).get(15, TimeUnit.SECONDS);
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                    assertEquals("Ready", db.query("SELECT status FROM stories WHERE id = ?", rs -> rs.getString(1), story).getFirst()));
            producer.send(new ProducerRecord<>("sprint-state-changed", Integer.toString(sprint), event)).get(15, TimeUnit.SECONDS);
            await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertEquals("Ready", db.query("SELECT status FROM stories WHERE id = ?", rs -> rs.getString(1), story).getFirst()));
        }
    }

    @Test
    void concurrentActivationCannotCreateTwoActiveSprints() throws Exception {
        project("ABCDE", "Demo");
        int first = sprint("ABCDE", "First");
        int second = sprint("ABCDE", "Second");
        String token = token("https://test.example/issuer", "projects-api", Instant.now().plusSeconds(300));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            Callable<Integer> activateFirst = () -> {
                start.await();
                return request("PATCH", "/api/v1/projects/ABCDE/sprints/" + first + "/activate", null, token).statusCode();
            };
            Callable<Integer> activateSecond = () -> {
                start.await();
                return request("PATCH", "/api/v1/projects/ABCDE/sprints/" + second + "/activate", null, token).statusCode();
            };
            var left = executor.submit(activateFirst);
            var right = executor.submit(activateSecond);
            start.countDown();
            assertEquals(List.of(200, 409), java.util.stream.Stream.of(left.get(30, TimeUnit.SECONDS),
                    right.get(30, TimeUnit.SECONDS)).sorted().toList());
        }
        assertEquals(1, count("SELECT count(*) FROM \"Sprints\" WHERE \"State\" = 'Active'"));
    }
}
