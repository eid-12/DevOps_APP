package com.cloudbase.service.deploy;

import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.model.ServiceSourceType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Project shared variables follow the project; variable references resolve within the project only. */
class ServiceVariableResolverTest {

    private final ServiceRepository services = mock(ServiceRepository.class);
    private final ServiceVariableResolver resolver = new ServiceVariableResolver(services);

    private static Map<String, Object> shared(String key, String value, String... serviceIds) {
        Map<String, Object> v = new HashMap<>();
        v.put("id", "svar-" + key);
        v.put("key", key);
        v.put("value", value);
        v.put("isSecret", false);
        v.put("serviceIds", List.of(serviceIds));
        return v;
    }

    private static ServiceEntity service(String id, String name, ProjectEntity project, Map<String, Object> env) {
        return ServiceEntity.builder().id(id).name(name).sourceType(ServiceSourceType.DOCKER)
                .envVars(new LinkedHashMap<>(env)).project(project).build();
    }

    private static String value(ServiceEntity s, String key) {
        return String.valueOf(((Map<?, ?>) s.getEnvVars().get(key)).get("value"));
    }

    /** Every password a database shows is one it uses, and none changes once the database was created with it. */
    @ParameterizedTest
    @CsvSource({"POSTGRESQL, DB_PASSWORD", "MYSQL, DB_PASSWORD DB_ROOT_PASSWORD", "REDIS, REDIS_PASSWORD", "MONGODB, MONGO_PASSWORD"})
    void aDatabaseGetsThePasswordsOfItsEngineOnce(String engine, String keys) {
        ServiceEntity database = service("svc-db", "db", ProjectEntity.builder().id("p").build(), Map.of());
        database.setSourceDetails(Map.of("dbType", engine));

        resolver.ensureDatabaseSecrets(database);
        Map<String, Object> created = database.getEnvVars();
        assertEquals(Set.of(keys.split(" ")), created.keySet());

        resolver.ensureDatabaseSecrets(database);
        assertEquals(created, database.getEnvVars());
    }

    @Test
    void sharedVariablesAreAddedUpdatedAndRemovedWithTheProject() {
        ProjectEntity project = ProjectEntity.builder().id("p").ownerId("u").name("p")
                .sharedVariables(new ArrayList<>(List.of(shared("API_KEY", "one", "svc-a")))).build();
        ServiceEntity app = service("svc-a", "app", project, Map.of());

        resolver.mergeSharedVariables(app);
        assertEquals("one", value(app, "API_KEY"));

        project.setSharedVariables(new ArrayList<>(List.of(shared("API_KEY", "two", "svc-a"))));
        resolver.mergeSharedVariables(app);
        assertEquals("two", value(app, "API_KEY"), "a changed shared value reaches the service");

        project.setSharedVariables(new ArrayList<>());
        resolver.mergeSharedVariables(app);
        assertFalse(app.getEnvVars().containsKey("API_KEY"), "a deleted shared variable must not linger");
    }

    @Test
    void unassigningASharedVariableRemovesItButTheServicesOwnValueWins() {
        ProjectEntity project = ProjectEntity.builder().id("p").ownerId("u").name("p")
                .sharedVariables(new ArrayList<>(List.of(shared("MODE", "shared", "svc-a"), shared("TOKEN", "t", "svc-a"))))
                .build();
        ServiceEntity app = service("svc-a", "app", project, Map.of("MODE", Map.of("value", "mine", "isSecret", false)));

        resolver.mergeSharedVariables(app);
        assertEquals("mine", value(app, "MODE"), "the service's own variable overrides the project one");
        assertEquals("t", value(app, "TOKEN"));

        project.setSharedVariables(new ArrayList<>(List.of(shared("MODE", "shared", "svc-a"), shared("TOKEN", "t"))));
        resolver.mergeSharedVariables(app);
        assertFalse(app.getEnvVars().containsKey("TOKEN"), "unassigned from this service");
        assertEquals("mine", value(app, "MODE"), "the service's own variable is never removed");
    }

    @Test
    void referencesResolveFromTheProjectAndItsOtherServicesOnly() {
        ProjectEntity project = ProjectEntity.builder().id("p").ownerId("u").name("p")
                .sharedVariables(new ArrayList<>(List.of(shared("REGION", "eu", "svc-x")))).build();
        ServiceEntity app = service("svc-a", "app", project, Map.of());
        ServiceEntity db = service("svc-db", "Main DB", project, Map.of("DB_PASSWORD", Map.of("value", "p@ss$1", "isSecret", true)));
        when(services.findByProject_Id("p")).thenReturn(List.of(app, db));

        List<Map<String, String>> out = resolver.resolveReferences(app, List.of(
                Map.of("name", "DATABASE_URL", "value", "postgres://cbuser:${{ main db.DB_PASSWORD }}@main-db:5432/main_db"),
                Map.of("name", "REGION", "value", "${{Project.REGION}}"),
                Map.of("name", "OTHER", "value", "${{stranger.SECRET}}"),
                Map.of("name", "PLAIN", "value", "no refs"))).env();

        assertEquals("postgres://cbuser:p@ss$1@main-db:5432/main_db", out.get(0).get("value"));
        assertEquals("eu", out.get(1).get("value"));
        assertEquals("${{stranger.SECRET}}", out.get(2).get("value"), "unknown references stay visible, never guessed");
        assertEquals("no refs", out.get(3).get("value"));
    }

    @Test
    void aDatabaseReferenceKeepsWorkingAfterTheDatabaseIsRenamed() {
        ProjectEntity project = ProjectEntity.builder().id("p").ownerId("u").name("p").build();
        ServiceEntity app = service("svc-a", "app", project, Map.of());
        ServiceEntity db = ServiceEntity.builder().id("svc-db").name("Orders Database").sourceType(ServiceSourceType.DATABASE)
                .sourceDetails(Map.of("dbType", "POSTGRESQL", ComposeGenerator.HOST_NAME_KEY, "orders-db"))
                .envVars(Map.of("DB_PASSWORD", Map.of("value", "pw", "isSecret", true))).project(project).build();
        when(services.findByProject_Id("p")).thenReturn(List.of(app, db));

        List<Map<String, String>> out = resolver.resolveReferences(app, List.of(
                Map.of("name", "A", "value", "${{orders-db.DB_PASSWORD}}"),
                Map.of("name", "B", "value", "${{Orders Database.DB_PASSWORD}}"))).env();
        assertEquals("pw", out.get(0).get("value"), "by the pinned host name");
        assertEquals("pw", out.get(1).get("value"), "by the current display name");
    }

    @Test
    void generatedDatabasePasswordsAreLongAndUrlSafe() {
        String a = ServiceVariableResolver.generatePassword();
        String b = ServiceVariableResolver.generatePassword();
        assertEquals(32, a.length());
        assertTrue(a.matches("[A-Za-z0-9]+"));
        assertFalse(a.equals(b));
    }
}
