package com.cloudbase.service.deploy;

import com.cloudbase.entity.ServiceEntity;

/** Stack names on the container host. Fixed per service, so repeating a deploy updates its stack. */
final class StackNames {

    private StackNames() {
    }

    static String of(ServiceEntity service) {
        return "cb-" + service.getProject().getId() + "-" + service.getId();
    }
}
