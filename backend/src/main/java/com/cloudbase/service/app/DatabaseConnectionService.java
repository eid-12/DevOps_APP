package com.cloudbase.service.app;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.DatabaseType;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.service.support.AccessGuard;
import com.cloudbase.service.support.EnvVars;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * How an app in the same project connects to a database. Host, port and schema come from the same definitions as the
 * compose file, so what is shown always matches the container.
 */
@Service
public class DatabaseConnectionService {

    private static final String USER = "cbuser";

    private final AccessGuard access;
    private final ComposeGenerator compose;

    public DatabaseConnectionService(AccessGuard access, ComposeGenerator compose) {
        this.access = access;
        this.compose = compose;
    }

    public Map<String, String> connectionOf(String serviceId, UserEntity user) {
        ServiceEntity service = access.service(serviceId, user);
        if (service.getSourceType() != ServiceSourceType.DATABASE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Not a database service");
        }
        return describe(service);
    }

    /**
     * "url" is the standard form most apps read (Node, Python, Go, PHP); Java gets "jdbcUrl". "appVariable" is a line
     * to paste into an app's variables: it references the password instead of copying it, and CloudBase fills it in at
     * deploy time (see ServiceVariableResolver). It uses the pinned host name, not the display name, so it keeps
     * working after the database is renamed.
     */
    Map<String, String> describe(ServiceEntity service) {
        DatabaseType type = DatabaseType.valueOf(String.valueOf(
                SourceDetails.of(service).getOrDefault("dbType", "POSTGRESQL")));
        String host = ComposeGenerator.serviceHostName(service);
        int port = compose.resolveContainerPort(service);
        String database = ComposeGenerator.databaseName(service);
        String passwordKey = switch (type) {
            case REDIS -> "REDIS_PASSWORD";
            case MONGODB -> "MONGO_PASSWORD";
            case POSTGRESQL, MYSQL -> "DB_PASSWORD";
        };
        String password = service.getEnvVars() == null ? "" : EnvVars.plainValue(service.getEnvVars().get(passwordKey));
        String credentials = (type == DatabaseType.REDIS ? "" : USER) + ":";
        String address = "@" + host + ":" + port + switch (type) {
            case POSTGRESQL, MYSQL -> "/" + database;
            case MONGODB -> "/?authSource=admin";
            case REDIS -> "";
        };
        String scheme = switch (type) {
            case POSTGRESQL -> "postgresql://";
            case MYSQL -> "mysql://";
            case MONGODB -> "mongodb://";
            case REDIS -> "redis://";
        };
        String variable = switch (type) {
            case POSTGRESQL, MYSQL -> "DATABASE_URL=";
            case MONGODB -> "MONGO_URL=";
            case REDIS -> "REDIS_URL=";
        };

        Map<String, String> info = new LinkedHashMap<>();
        info.put("dbType", type.name());
        info.put("host", host);
        info.put("containerName", service.getContainerName() != null
                ? service.getContainerName() : compose.resolveContainerName(service));
        info.put("port", String.valueOf(port));
        info.put("internal", "true");
        if (type == DatabaseType.POSTGRESQL || type == DatabaseType.MYSQL) {
            info.put("database", database);
            info.put("jdbcUrl", "jdbc:" + scheme + host + ":" + port + "/" + database);
        }
        if (type != DatabaseType.REDIS) {
            info.put("username", USER);
        }
        info.put("password", password);
        info.put("url", scheme + credentials + urlEncode(password) + address);
        info.put("appVariable", variable + scheme + credentials + "${{" + host + "." + passwordKey + "}}" + address);
        return info;
    }

    /** A password chosen by the user may contain characters that would break a connection URL. */
    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
