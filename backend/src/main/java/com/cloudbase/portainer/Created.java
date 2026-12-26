package com.cloudbase.portainer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Docker's answer to creating something. */
@JsonIgnoreProperties(ignoreUnknown = true)
record Created(@JsonProperty("Id") String id) {
}
