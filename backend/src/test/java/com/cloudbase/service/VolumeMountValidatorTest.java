package com.cloudbase.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VolumeMountValidatorTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "/data", "/var/lib/ghost/content", "/home/node/.n8n", "/usr/share/nginx/html", "/usr/local/apache2/htdocs",
            "/usr/src/app/uploads"
    })
    void anAppsOwnFilesCanBeKept(String path) {
        assertThat(VolumeMountValidator.normalizeAndValidate(path)).isEqualTo(path);
    }

    @ParameterizedTest
    @CsvSource({"/data/, /data", "//srv//files, /srv/files", "' /data ', /data"})
    void aPathIsTidiedUp(String typed, String kept) {
        assertThat(VolumeMountValidator.normalizeAndValidate(typed)).isEqualTo(kept);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/", "/etc", "/etc/nginx", "/proc/sys", "/sys", "/dev/shm", "/run/secrets", "/var/run/docker.sock", "/root",
            "/root/.ssh", "/usr", "/usr/bin", "/usr/lib/node_modules", "/USR/BIN", "/usr/share", "/usr/local", "/usr/src",
            "/usr/local/bin", "/usr/local/lib/python3.12", "//usr//local//bin/", "data", "/data/../etc", "/a:b", "/a b"
    })
    void theSystemAndAnythingUnclearIsRefused(String path) {
        assertThatThrownBy(() -> VolumeMountValidator.normalizeAndValidate(path)).isInstanceOf(ResponseStatusException.class);
    }
}
