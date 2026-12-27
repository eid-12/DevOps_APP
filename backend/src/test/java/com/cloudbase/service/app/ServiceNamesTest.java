package com.cloudbase.service.app;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.repository.ServiceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ServiceNamesTest {

    private final ServiceRepository services = mock(ServiceRepository.class);
    private final ServiceNames names = new ServiceNames(services);

    @BeforeEach
    void aRenamedDatabaseAndAnApp() {
        when(services.findByProject_Id("p")).thenReturn(List.of(
                ServiceEntity.builder().id("db").name("orders").sourceType(ServiceSourceType.DATABASE)
                        .sourceDetails(Map.of(ComposeGenerator.HOST_NAME_KEY, "postgres")).build(),
                ServiceEntity.builder().id("web").name("My Web").sourceType(ServiceSourceType.DOCKER).build()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres", "Orders", "my-web", " MY WEB ", "watchtower", "متجر", "--"})
    void aNameThatWouldNotLeadToOneServiceIsRefused(String name) {
        assertThrows(ResponseStatusException.class, () -> names.require("p", null, name));
    }

    @Test
    void aFreeNameIsTidiedUpAndAServiceMayTakeItsOwnBack() {
        assertEquals("web 2", names.require("p", null, " web 2 "));
        assertEquals("postgres", names.require("p", "db", "postgres"));
    }
}
