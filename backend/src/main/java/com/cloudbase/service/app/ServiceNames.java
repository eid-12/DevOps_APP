package com.cloudbase.service.app;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.portainer.ComposeGenerator;
import com.cloudbase.repository.ServiceRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;

/**
 * A service's name is also its address inside the project and what variables refer to it by. Two services with one
 * address would share it: an app would reach now one database, now the other.
 */
@Component
class ServiceNames {

    /** The name of the sidecar that every stack may hold. */
    private static final Set<String> RESERVED = Set.of("watchtower");

    private final ServiceRepository services;

    ServiceNames(ServiceRepository services) {
        this.services = services;
    }

    /**
     * @param serviceId the service that gets the name; null for a new one
     * @return the name without spaces around it
     */
    String require(String projectId, String serviceId, String typed) {
        String name = typed.trim();
        String address = ComposeGenerator.sanitizeName(name);
        if (address.replace("-", "").isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Use at least one English letter or digit in the name: your other services reach this one by it.");
        }
        if (RESERVED.contains(address)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "\"" + name + "\" is used by CloudBase. Choose another name.");
        }
        for (ServiceEntity other : services.findByProject_Id(projectId)) {
            boolean taken = address.equals(ComposeGenerator.serviceHostName(other))
                    || address.equals(ComposeGenerator.sanitizeName(other.getName().trim()));
            if (taken && !other.getId().equals(serviceId)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This project already has a service named \""
                        + other.getName() + "\". Choose another name: services reach each other by it.");
            }
        }
        return name;
    }
}
