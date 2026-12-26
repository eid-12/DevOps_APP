package com.cloudbase.service.app;

import com.cloudbase.dto.RuntimeDtos.DatabaseConnection;
import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.service.PlatformSettingsService;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** What the user is told to connect to must be exactly what the database container was created with. */
class DatabaseConnectionServiceTest {

    private final ComposeGenerator compose = new ComposeGenerator(mock(PlatformSettingsService.class), false);

    private DatabaseConnection connectionFor(String name, String dbType, Map<String, Object> extra, String password) {
        Map<String, Object> src = new HashMap<>(Map.of("dbType", dbType));
        src.putAll(extra);
        String key = switch (dbType) { case "REDIS" -> "REDIS_PASSWORD"; case "MONGODB" -> "MONGO_PASSWORD"; default -> "DB_PASSWORD"; };
        ServiceEntity db = ServiceEntity.builder().id("svc-db").name(name).sourceType(ServiceSourceType.DATABASE)
                .status(ServiceStatus.RUNNING).sourceDetails(src).quotaMemoryMb(256).quotaCpuMilli(250)
                .envVars(new HashMap<>(Map.of(key, Map.of("value", password, "isSecret", true))))
                .project(ProjectEntity.builder().id("p").ownerId("u1").name("p").build()).build();
        return new DatabaseConnectionService(null, compose).describe(db);
    }

    @Test
    void postgresConnectionMatchesTheSchemaTheContainerCreates() {
        DatabaseConnection info = connectionFor("my-db", "POSTGRESQL", Map.of(), "pw123");
        assertEquals("my_db", info.database(), "the container runs POSTGRES_DB=my_db");
        assertEquals("my-db", info.host());
        assertEquals("postgresql://cbuser:pw123@my-db:5432/my_db", info.url());
        assertEquals("jdbc:postgresql://my-db:5432/my_db", info.jdbcUrl());
        assertEquals("DATABASE_URL=postgresql://cbuser:${{my-db.DB_PASSWORD}}@my-db:5432/my_db", info.appVariable());
    }

    @Test
    void aRenamedDatabaseKeepsItsPinnedAddress() {
        DatabaseConnection info = connectionFor("Orders", "MYSQL",
                Map.of(ComposeGenerator.DB_NAME_KEY, "shop_db", ComposeGenerator.HOST_NAME_KEY, "shop-db"), "pw");
        assertEquals("mysql://cbuser:pw@shop-db:3306/shop_db", info.url());
        assertEquals("DATABASE_URL=mysql://cbuser:${{shop-db.DB_PASSWORD}}@shop-db:3306/shop_db", info.appVariable(),
                "the reference uses the stable host name, not the current display name");
    }

    @Test
    void passwordsWithSpecialCharactersCannotBreakTheUrl() {
        DatabaseConnection info = connectionFor("cache", "REDIS", Map.of(), "a@b:c/d#e f");
        assertEquals("redis://:a%40b%3Ac%2Fd%23e%20f@cache:6379", info.url());
        assertTrue(info.appVariable().startsWith("REDIS_URL=redis://:${{cache.REDIS_PASSWORD}}@cache:6379"));
    }
}
